package com.firesafety.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

@Service
public class SceneModelAssetService {
    public static final int MAX_BYTES = 16 * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final GlbInspector inspector;
    private final ObjectStorageService storage;

    @Value("${firesafety.scene-model.total-byte-limit:268435456}")
    private long totalByteLimit;

    public SceneModelAssetService(JdbcTemplate jdbc, ObjectMapper mapper, GlbInspector inspector) {
        this(jdbc, mapper, inspector, null);
    }

    @Autowired
    public SceneModelAssetService(JdbcTemplate jdbc, ObjectMapper mapper, GlbInspector inspector,
                                  ObjectStorageService storage) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.inspector = inspector;
        this.storage = storage;
    }

    @Transactional
    public Asset upload(String name, String sceneType, MultipartFile file, Long actorId) {
        if (actorId == null) throw new BusinessException(ResultCode.UNAUTHORIZED, "请使用已绑定的业务身份");
        String label = name == null ? "" : name.strip();
        if (label.isEmpty() || label.length() > 120 || label.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("模型名称应为 1–120 字符且不能含控制字符");
        }
        if (sceneType == null || sceneType.isBlank() || jdbc.queryForObject("""
                SELECT COUNT(*) FROM system_dict_item i JOIN system_dict_type t ON t.type_key=i.type_key
                WHERE i.type_key='scene_type' AND i.item_key=? AND i.enabled AND t.enabled
                """, Integer.class, sceneType) != 1) {
            throw invalid("请选择已启用的场景类型");
        }
        String filename = file == null ? "" : file.getOriginalFilename();
        filename = filename == null ? "" : filename.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1).strip();
        if (filename.isEmpty() || filename.length() > 200 || filename.codePoints().anyMatch(Character::isISOControl)
                || !filename.toLowerCase().endsWith(".glb")) {
            throw invalid("请选择 .glb 模型文件");
        }
        if (file.isEmpty() || file.getSize() > MAX_BYTES) throw invalid("模型文件应不超过 16 MiB");
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException failure) {
            throw new BusinessException("读取模型文件失败", failure);
        }
        if (content.length == 0 || content.length > MAX_BYTES) throw invalid("模型文件应不超过 16 MiB");
        GlbInspector.Inspection inspection = inspector.inspect(content);
        String nodes;
        try {
            nodes = mapper.writeValueAsString(inspection.nodes());
        } catch (IOException failure) {
            throw new IllegalStateException("无法序列化模型节点", failure);
        }
        lockCapacity();
        long usedBytes = usedBytes();
        if (totalByteLimit <= 0) throw new IllegalStateException("模型资产总容量配置必须大于零");
        if (usedBytes > totalByteLimit - content.length) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "模型资产总容量不足，请归档未引用的停用模型");
        }
        String digest = sha256(content);
        long id = jdbc.queryForObject("""
                INSERT INTO scene_model_asset(name,scene_type,original_filename,byte_length,sha256,nodes,mesh_count,uploaded_by)
                VALUES (?,?,?,?,?,?::jsonb,?,?) RETURNING id
                """, Long.class, label, sceneType, filename, content.length, digest, nodes,
                inspection.meshCount(), actorId);
        if (storage != null && storage.isEnabled()) {
            String objectKey = storage.putObject("scene-models/" + id + "-" + digest + ".glb", content,
                    "model/gltf-binary");
            jdbc.update("UPDATE scene_model_asset SET storage_object_key=? WHERE id=?", objectKey, id);
        } else {
            jdbc.update("INSERT INTO scene_model_blob(asset_id,content) VALUES (?,?)", id, content);
        }
        return get(id);
    }

    @Transactional(readOnly = true)
    public Usage usage() {
        return new Usage(usedBytes(), totalByteLimit);
    }

    private long usedBytes() {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(byte_length),0) FROM scene_model_asset WHERE archived_at IS NULL
                """, Long.class);
    }

    private void lockSceneReferences() {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(739163841)", Object.class);
    }

    private void lockCapacity() {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(739163842)", Object.class);
    }

    @Transactional(readOnly = true)
    public PageResult<Summary> list(long current, long size) {
        if (current < 1 || size < 1 || size > 100) throw invalid("页码或每页条数无效");
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM scene_model_asset", Long.class);
        long offset;
        try {
            offset = Math.multiplyExact(current - 1, size);
        } catch (ArithmeticException failure) {
            throw invalid("页码过大");
        }
        List<Summary> records = jdbc.query("""
                SELECT id,name,scene_type,original_filename,byte_length,sha256,
                       jsonb_array_length(nodes) AS node_count,mesh_count,enabled,uploaded_by,
                       created_at,updated_at,archived_at,archived_by
                FROM scene_model_asset ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> summary(rs), size, offset);
        return PageResult.of(current, size, total, records);
    }

    @Transactional(readOnly = true)
    public Asset get(long id) {
        try {
            return jdbc.queryForObject("""
                    SELECT id,name,scene_type,original_filename,byte_length,sha256,nodes::text AS nodes,
                           mesh_count,enabled,uploaded_by,created_at,updated_at,archived_at,archived_by
                    FROM scene_model_asset WHERE id=?
                    """, (rs, row) -> asset(rs), id);
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
    }

    public record ModelStream(long byteLength, java.util.function.Supplier<InputStream> opener) {}

    @Transactional(readOnly = true)
    public ModelStream contentStream(long id) {
        String objectKey;
        Long byteLength;
        try {
            var meta = jdbc.queryForMap("""
                    SELECT storage_object_key, byte_length FROM scene_model_asset WHERE id=? AND archived_at IS NULL
                    """, id);
            objectKey = (String) meta.get("storage_object_key");
            byteLength = meta.get("byte_length") instanceof Number n ? n.longValue() : null;
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
        if (objectKey != null && !objectKey.isBlank()) {
            if (storage == null || !storage.isEnabled()) {
                throw new BusinessException(ResultCode.BUSINESS_ERROR, "模型保存在 MinIO 对象存储，但当前未启用 MinIO");
            }
            long length = byteLength != null ? byteLength : -1L;
            return new ModelStream(length, () -> storage.openObjectStream(objectKey));
        }
        try {
            byte[] bytes = jdbc.queryForObject("""
                    SELECT b.content FROM scene_model_blob b JOIN scene_model_asset a ON a.id=b.asset_id
                    WHERE a.id=? AND a.archived_at IS NULL
                    """, byte[].class, id);
            if (bytes == null) throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
            return new ModelStream(bytes.length, () -> new ByteArrayInputStream(bytes));
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
    }

    @Transactional(readOnly = true)
    public byte[] content(long id) {
        String objectKey;
        try {
            objectKey = jdbc.queryForObject("""
                    SELECT storage_object_key FROM scene_model_asset WHERE id=? AND archived_at IS NULL
                    """, String.class, id);
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
        if (objectKey != null && !objectKey.isBlank()) {
            if (storage == null || !storage.isEnabled()) {
                throw new IllegalStateException("模型保存在 MinIO 对象存储，但当前未启用 MinIO");
            }
            return storage.getObject(objectKey);
        }
        try {
            return jdbc.queryForObject("""
                    SELECT b.content FROM scene_model_blob b JOIN scene_model_asset a ON a.id=b.asset_id
                    WHERE a.id=? AND a.archived_at IS NULL
                    """, byte[].class, id);
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
    }

    @Transactional
    public Asset setEnabled(long id, boolean enabled) {
        lockSceneReferences();
        if (jdbc.update("UPDATE scene_model_asset SET enabled=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND archived_at IS NULL",
                enabled, id) != 1) {
            Asset asset = get(id);
            if (asset.archivedAt() != null) throw invalid("已归档模型不能启用或停用");
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
        return get(id);
    }

    @Transactional
    public Asset archive(long id, Long actorId) {
        if (actorId == null) throw new BusinessException(ResultCode.UNAUTHORIZED, "请使用已绑定的业务身份");
        // Share the lock with draft, publication, and enable/disable changes.
        lockSceneReferences();
        lockCapacity();
        Asset asset = get(id);
        if (asset.archivedAt() != null) return asset;
        if (asset.enabled()) throw invalid("请先停用模型资产再归档");
        boolean referenced = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM scene_composition_draft
                    WHERE asset_id=? OR EXISTS(
                        SELECT 1 FROM jsonb_array_elements(floor_bindings) AS f WHERE (f->>'assetId')::bigint=?
                    )
                ) OR EXISTS(
                    SELECT 1 FROM scene_composition_publication
                    WHERE asset_id=? OR EXISTS(
                        SELECT 1 FROM jsonb_array_elements(floor_bindings) AS f WHERE (f->>'assetId')::bigint=?
                    )
                )
                """, Boolean.class, id, id, id, id));
        if (referenced) throw invalid("模型已被草稿或发布版本引用，不能归档");
        String objectKey = jdbc.queryForObject(
                "SELECT storage_object_key FROM scene_model_asset WHERE id=?", String.class, id);
        if (objectKey != null && !objectKey.isBlank()) {
            if (storage != null && storage.isEnabled()) {
                storage.deleteObject(objectKey);
            }
            jdbc.update("DELETE FROM scene_model_blob WHERE asset_id=?", id);
        } else if (jdbc.update("DELETE FROM scene_model_blob WHERE asset_id=?", id) != 1) {
            throw new IllegalStateException("模型资产文件缺失，归档已取消");
        }
        jdbc.update("""
                UPDATE scene_model_asset SET storage_object_key=NULL,archived_at=CURRENT_TIMESTAMP,archived_by=?,updated_at=CURRENT_TIMESTAMP
                WHERE id=?
                """, actorId, id);
        return get(id);
    }

    private Asset asset(ResultSet rs) throws SQLException {
        List<GlbInspector.NodeInfo> nodes;
        try {
            nodes = mapper.readValue(rs.getString("nodes"), new TypeReference<>() {});
        } catch (IOException failure) {
            throw new IllegalStateException("模型资产节点元数据损坏", failure);
        }
        return new Asset(rs.getLong("id"), rs.getString("name"), rs.getString("scene_type"),
                rs.getString("original_filename"), rs.getInt("byte_length"), rs.getString("sha256").strip(),
                nodes, rs.getInt("mesh_count"), rs.getBoolean("enabled"),
                rs.getObject("uploaded_by", Long.class), rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("updated_at").toLocalDateTime(),
                rs.getTimestamp("archived_at") == null ? null : rs.getTimestamp("archived_at").toLocalDateTime(),
                rs.getObject("archived_by", Long.class));
    }

    private Summary summary(ResultSet rs) throws SQLException {
        return new Summary(rs.getLong("id"), rs.getString("name"), rs.getString("scene_type"),
                rs.getString("original_filename"), rs.getInt("byte_length"), rs.getString("sha256").strip(),
                rs.getInt("node_count"), rs.getInt("mesh_count"), rs.getBoolean("enabled"),
                rs.getObject("uploaded_by", Long.class), rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("updated_at").toLocalDateTime(),
                rs.getTimestamp("archived_at") == null ? null : rs.getTimestamp("archived_at").toLocalDateTime(),
                rs.getObject("archived_by", Long.class));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 不可用", impossible);
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR, message);
    }

    public record Asset(long id, String name, String sceneType, String originalFilename, int byteLength,
                        String sha256, List<GlbInspector.NodeInfo> nodes, int meshCount, boolean enabled,
                        Long uploadedBy, LocalDateTime createdAt, LocalDateTime updatedAt,
                        LocalDateTime archivedAt, Long archivedBy) {}
    public record Summary(long id, String name, String sceneType, String originalFilename, int byteLength,
                          String sha256, int nodeCount, int meshCount, boolean enabled,
                          Long uploadedBy, LocalDateTime createdAt, LocalDateTime updatedAt,
                          LocalDateTime archivedAt, Long archivedBy) {}
    public record Usage(long usedBytes, long limitBytes) {}
}

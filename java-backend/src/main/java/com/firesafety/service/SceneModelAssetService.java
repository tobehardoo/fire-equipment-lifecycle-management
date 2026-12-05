package com.firesafety.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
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

    public SceneModelAssetService(JdbcTemplate jdbc, ObjectMapper mapper, GlbInspector inspector) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.inspector = inspector;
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
        long id = jdbc.queryForObject("""
                INSERT INTO scene_model_asset(name,scene_type,original_filename,byte_length,sha256,nodes,mesh_count,uploaded_by)
                VALUES (?,?,?,?,?,?::jsonb,?,?) RETURNING id
                """, Long.class, label, sceneType, filename, content.length, sha256(content), nodes,
                inspection.meshCount(), actorId);
        jdbc.update("INSERT INTO scene_model_blob(asset_id,content) VALUES (?,?)", id, content);
        return get(id);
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
                       jsonb_array_length(nodes) AS node_count,mesh_count,enabled,uploaded_by,created_at,updated_at
                FROM scene_model_asset ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> summary(rs), size, offset);
        return PageResult.of(current, size, total, records);
    }

    @Transactional(readOnly = true)
    public Asset get(long id) {
        try {
            return jdbc.queryForObject("""
                    SELECT id,name,scene_type,original_filename,byte_length,sha256,nodes::text AS nodes,
                           mesh_count,enabled,uploaded_by,created_at,updated_at
                    FROM scene_model_asset WHERE id=?
                    """, (rs, row) -> asset(rs), id);
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
    }

    @Transactional(readOnly = true)
    public byte[] content(long id) {
        try {
            return jdbc.queryForObject("""
                    SELECT b.content FROM scene_model_blob b JOIN scene_model_asset a ON a.id=b.asset_id
                    WHERE a.id=?
                    """, byte[].class, id);
        } catch (EmptyResultDataAccessException missing) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
    }

    @Transactional
    public Asset setEnabled(long id, boolean enabled) {
        if (jdbc.update("UPDATE scene_model_asset SET enabled=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",
                enabled, id) != 1) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模型资产不存在");
        }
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
                rs.getTimestamp("updated_at").toLocalDateTime());
    }

    private Summary summary(ResultSet rs) throws SQLException {
        return new Summary(rs.getLong("id"), rs.getString("name"), rs.getString("scene_type"),
                rs.getString("original_filename"), rs.getInt("byte_length"), rs.getString("sha256").strip(),
                rs.getInt("node_count"), rs.getInt("mesh_count"), rs.getBoolean("enabled"),
                rs.getObject("uploaded_by", Long.class), rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("updated_at").toLocalDateTime());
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
                        Long uploadedBy, LocalDateTime createdAt, LocalDateTime updatedAt) {}
    public record Summary(long id, String name, String sceneType, String originalFilename, int byteLength,
                          String sha256, int nodeCount, int meshCount, boolean enabled,
                          Long uploadedBy, LocalDateTime createdAt, LocalDateTime updatedAt) {}
}

package com.firesafety.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Draft edits never change the public display; publication copies a validated snapshot. */
@Service
public class SceneCompositionService {
    private static final String BUILDINGS = """
            SELECT DISTINCT BTRIM(building) FROM placement_location
            WHERE deleted=0 AND NULLIF(BTRIM(building),'') IS NOT NULL ORDER BY 1
            """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SceneModelAssetService assets;
    private final GlbInspector inspector;

    public SceneCompositionService(JdbcTemplate jdbc, ObjectMapper json, SceneModelAssetService assets,
                                   GlbInspector inspector) {
        this.jdbc = jdbc;
        this.json = json;
        this.assets = assets;
        this.inspector = inspector;
    }

    @Transactional(readOnly = true)
    public List<String> buildings() {
        return jdbc.queryForList(BUILDINGS, String.class);
    }

    @Transactional(readOnly = true)
    public Draft draft() {
        return jdbc.queryForObject("""
                SELECT revision,asset_id,bindings::text AS bindings,updated_by,updated_at
                FROM scene_composition_draft WHERE id=1
                """, (rs, row) -> new Draft(rs.getLong("revision"), rs.getObject("asset_id", Long.class),
                decode(rs.getString("bindings")), rs.getObject("updated_by", Long.class),
                rs.getTimestamp("updated_at").toLocalDateTime()));
    }

    @Transactional
    public Draft save(long expectedRevision, Long assetId, List<Binding> bindings, Long actorId) {
        requireActor(actorId);
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(739163841)", Object.class);
        if (expectedRevision < 0 || bindings == null) throw invalid("草稿版本或楼栋绑定无效");
        if (assetId == null && !bindings.isEmpty()) throw invalid("请先选择模型资产");
        if (assetId != null) {
            SceneModelAssetService.Asset asset = eligibleAsset(assetId);
            validateBindings(asset, bindings, false);
        }
        int changed = jdbc.update("""
                UPDATE scene_composition_draft
                SET revision=revision+1,asset_id=?,bindings=?::jsonb,updated_by=?,updated_at=CURRENT_TIMESTAMP
                WHERE id=1 AND revision=?
                """, assetId, encode(bindings), actorId, expectedRevision);
        if (changed != 1) throw new BusinessException(ResultCode.BUSINESS_ERROR, "草稿已被其他管理员修改，请刷新后重试");
        return draft();
    }

    @Transactional
    public Publication publish(long expectedRevision, Long actorId) {
        requireActor(actorId);
        // Serialize concurrent publishers, then check the draft revision under the same lock.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(739163841)", Object.class);
        Draft draft = draft();
        if (draft.revision() != expectedRevision) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "草稿版本已变化，请刷新后重试");
        }
        if (draft.assetId() == null) throw invalid("请先选择模型资产");
        SceneModelAssetService.Asset asset = eligibleAsset(draft.assetId());
        validateBindings(asset, draft.bindings(), true);
        if ("campus".equals(asset.sceneType())) {
            Set<Integer> reachable = inspector.inspect(assets.content(asset.id())).reachableNodes();
            if (draft.bindings().stream().anyMatch(item -> item.nodeIndex() != null
                    && !reachable.contains(item.nodeIndex()))) {
                throw invalid("绑定的模型节点不在默认可见场景中");
            }
        }
        jdbc.update("UPDATE scene_composition_publication SET active=false WHERE active");
        long id = jdbc.queryForObject("""
                INSERT INTO scene_composition_publication(asset_id,scene_type,bindings,active,published_by)
                VALUES (?,?,?::jsonb,true,?) RETURNING id
                """, Long.class, asset.id(), asset.sceneType(), encode(draft.bindings()), actorId);
        return publication(id);
    }

    @Transactional(readOnly = true)
    public Publication active() {
        List<Publication> found = jdbc.query("""
                SELECT id,asset_id,scene_type,bindings::text AS bindings,published_by,published_at
                FROM scene_composition_publication WHERE active
                """, (rs, row) -> publication(rs));
        return found.isEmpty() ? null : found.get(0);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public byte[] activeModel(long publicationId) {
        Publication published = active();
        if (published == null || published.id() != publicationId) {
            throw new BusinessException(ResultCode.NOT_FOUND, "场景版本已更新");
        }
        return assets.content(published.assetId());
    }

    private Publication publication(long id) {
        return jdbc.queryForObject("""
                SELECT id,asset_id,scene_type,bindings::text AS bindings,published_by,published_at
                FROM scene_composition_publication WHERE id=?
                """, (rs, row) -> publication(rs), id);
    }

    private Publication publication(ResultSet rs) throws SQLException {
        return new Publication(rs.getLong("id"), rs.getLong("asset_id"), rs.getString("scene_type"),
                decode(rs.getString("bindings")), rs.getLong("published_by"),
                rs.getTimestamp("published_at").toLocalDateTime());
    }

    private SceneModelAssetService.Asset eligibleAsset(long id) {
        SceneModelAssetService.Asset asset = assets.get(id);
        if (!asset.enabled()) throw invalid("模型资产已停用，不能保存或发布场景");
        if (!Set.of("campus", "building").contains(asset.sceneType())) {
            throw invalid("模型资产类型不支持场景发布");
        }
        return asset;
    }

    private void validateBindings(SceneModelAssetService.Asset asset, List<Binding> bindings, boolean publishing) {
        List<String> available = buildings();
        if (bindings.size() > 100 || available.size() > 100) throw invalid("场景最多支持 100 栋楼");
        Set<String> names = new HashSet<>();
        Set<Integer> nodes = new HashSet<>();
        for (Binding item : bindings) {
            if (item == null || item.building() == null || !available.contains(item.building())
                    || !names.add(item.building())) throw invalid("楼栋绑定必须唯一且来自当前已登记楼栋");
            if (!finite(item.x(), 10_000) || !finite(item.y(), 10_000) || !finite(item.z(), 10_000)
                    || !finite(item.rotationY(), 360) || !Double.isFinite(item.scale())
                    || item.scale() < 0.01 || item.scale() > 100) {
                throw invalid("楼栋坐标、旋转或缩放无效");
            }
            if ("building".equals(asset.sceneType())) {
                if (item.nodeIndex() != null) throw invalid("单栋模板实例不能绑定模型节点");
            } else if (item.rotationY() != 0 || item.scale() != 1) {
                throw invalid("完整园区模型的楼栋绑定不能旋转或缩放节点");
            } else if (item.nodeIndex() != null) {
                int index = item.nodeIndex();
                if (asset.nodes().stream().noneMatch(node -> node.index() == index) || !nodes.add(index)) {
                    throw invalid("园区模型节点索引无效或重复");
                }
            }
        }
        if (publishing && (bindings.isEmpty() || !names.equals(new HashSet<>(available)))) {
            throw invalid("发布前必须为每一栋已登记楼栋建立唯一绑定");
        }
    }

    private static boolean finite(double value, double maxAbs) {
        return Double.isFinite(value) && Math.abs(value) <= maxAbs;
    }

    private String encode(List<Binding> bindings) {
        try {
            return json.writeValueAsString(bindings);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("无法序列化场景绑定", failure);
        }
    }

    private List<Binding> decode(String raw) {
        try {
            return json.readValue(raw, new TypeReference<>() {});
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("场景绑定数据损坏", failure);
        }
    }

    private static void requireActor(Long actorId) {
        if (actorId == null) throw new BusinessException(ResultCode.UNAUTHORIZED, "请使用已绑定的业务身份");
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR, message);
    }

    public record Binding(String building, Integer nodeIndex, double x, double y, double z,
                          double rotationY, double scale) {}
    public record Draft(long revision, Long assetId, List<Binding> bindings, Long updatedBy,
                        LocalDateTime updatedAt) {}
    public record Publication(long id, long assetId, String sceneType, List<Binding> bindings,
                              long publishedBy, LocalDateTime publishedAt) {}
}

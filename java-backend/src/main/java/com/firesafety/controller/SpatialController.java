package com.firesafety.controller;

import com.firesafety.auth.BusinessAuthority;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.auth.BusinessPermission;
import com.firesafety.auth.BusinessSelfRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 空间三级架构管理：区域（Region）→ 楼栋（Building）→ 楼层/点位（PlacementLocation）。
 */
@RestController
@RequestMapping("/api/spatial")
public class SpatialController {

    private final JdbcTemplate jdbc;

    public SpatialController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record RegionDraft(String code, String name, Integer sortOrder, Boolean enabled) {}
    public record BuildingDraft(Long regionId, String code, String name, Integer sortOrder, Boolean enabled) {}

    public record LocationNode(
            Long id, String locationCode, String name, String building, String floor, String area,
            Long regionId, Long buildingId, String categoryRequired, Long responsibleUserId, String description
    ) {}
    public record BuildingNode(Long id, Long regionId, String code, String name, Integer sortOrder, Boolean enabled, List<String> floors, List<LocationNode> locations) {}
    public record RegionNode(Long id, String code, String name, Integer sortOrder, Boolean enabled, List<BuildingNode> buildings) {}

    @BusinessSelfRead
    @GetMapping("/tree")
    public Result<List<RegionNode>> tree(@RequestParam(defaultValue = "false") boolean includeDisabled) {
        BusinessAuthority authority = BusinessAuthority.current();
        BusinessDataScope scope;
        if (includeDisabled) {
            if (!authority.allows("masterdata.manage")) {
                throw new BusinessException(ResultCode.FORBIDDEN, "当前任职未获得空间架构管理权限");
            }
            scope = authority.scope("masterdata.manage");
        } else {
            scope = authority.unionScope();
        }
        if (scope.restricted() && scope.locationIds().isEmpty()) {
            return Result.success(List.of());
        }
        String regionSql = includeDisabled
                ? "SELECT id, code, name, sort_order, enabled FROM site_region ORDER BY sort_order, id"
                : "SELECT id, code, name, sort_order, enabled FROM site_region WHERE enabled = true ORDER BY sort_order, id";
        List<Map<String, Object>> regionRows = jdbc.queryForList(regionSql);

        String buildingSql = includeDisabled
                ? "SELECT id, region_id, code, name, sort_order, enabled FROM site_building ORDER BY sort_order, id"
                : "SELECT id, region_id, code, name, sort_order, enabled FROM site_building WHERE enabled = true ORDER BY sort_order, id";
        List<Map<String, Object>> buildingRows = jdbc.queryForList(buildingSql);

        List<Map<String, Object>> locRows = jdbc.queryForList(
                "SELECT id, location_code, name, building, floor, area, region_id, building_id, " +
                "category_required, responsible_user_id, description " +
                "FROM placement_location WHERE deleted = 0 ORDER BY building, floor, id");

        Map<Long, List<LocationNode>> locsByBuilding = new LinkedHashMap<>();
        for (Map<String, Object> row : locRows) {
            Long locId = ((Number) row.get("id")).longValue();
            if (scope.restricted() && !scope.locationIds().contains(locId)) {
                continue;
            }
            Long bId = row.get("building_id") == null ? null : ((Number) row.get("building_id")).longValue();
            Long rId = row.get("region_id") == null ? null : ((Number) row.get("region_id")).longValue();
            Long respId = row.get("responsible_user_id") == null ? null : ((Number) row.get("responsible_user_id")).longValue();
            if (bId == null) continue;
            locsByBuilding.computeIfAbsent(bId, k -> new ArrayList<>()).add(new LocationNode(
                    locId,
                    (String) row.get("location_code"),
                    (String) row.get("name"),
                    (String) row.get("building"),
                    (String) row.get("floor"),
                    (String) row.get("area"),
                    rId,
                    bId,
                    (String) row.get("category_required"),
                    respId,
                    (String) row.get("description")
            ));
        }

        Map<Long, List<BuildingNode>> buildingsByRegion = new LinkedHashMap<>();
        for (Map<String, Object> row : buildingRows) {
            Long bId = ((Number) row.get("id")).longValue();
            Long rId = ((Number) row.get("region_id")).longValue();
            List<LocationNode> locs = locsByBuilding.getOrDefault(bId, List.of());
            if (scope.restricted() && locs.isEmpty()) {
                continue;
            }
            List<String> floors = locs.stream()
                    .map(LocationNode::floor)
                    .filter(StringUtils::hasText)
                    .distinct()
                    .toList();
            buildingsByRegion.computeIfAbsent(rId, k -> new ArrayList<>()).add(new BuildingNode(
                    bId,
                    rId,
                    (String) row.get("code"),
                    (String) row.get("name"),
                    ((Number) row.get("sort_order")).intValue(),
                    (Boolean) row.get("enabled"),
                    floors,
                    locs
            ));
        }

        List<RegionNode> result = new ArrayList<>();
        for (Map<String, Object> row : regionRows) {
            Long rId = ((Number) row.get("id")).longValue();
            List<BuildingNode> blds = buildingsByRegion.getOrDefault(rId, List.of());
            if (scope.restricted() && blds.isEmpty()) {
                continue;
            }
            result.add(new RegionNode(
                    rId,
                    (String) row.get("code"),
                    (String) row.get("name"),
                    ((Number) row.get("sort_order")).intValue(),
                    (Boolean) row.get("enabled"),
                    blds
            ));
        }
        return Result.success(result);
    }

    @BusinessPermission("masterdata.manage")
    @BusinessWrite
    @PostMapping("/regions")
    public Result<Long> createRegion(@RequestBody RegionDraft draft) {
        if (!StringUtils.hasText(draft.code()) || !StringUtils.hasText(draft.name())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "片区编码和名称不能为空");
        }
        String code = draft.code().trim().toLowerCase();
        if (!code.matches("[a-z0-9_-]{2,40}")) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "片区编码仅支持 2-40 位小写字母、数字、下划线或短横线");
        }
        try {
            Long id = jdbc.queryForObject(
                    "INSERT INTO site_region (code, name, sort_order, enabled) VALUES (?, ?, ?, ?) RETURNING id",
                    Long.class,
                    code,
                    draft.name().trim(),
                    draft.sortOrder() == null ? 10 : draft.sortOrder(),
                    draft.enabled() == null || draft.enabled()
            );
            return Result.success(id);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "片区编码已存在：" + code);
        }
    }

    @BusinessPermission("masterdata.manage")
    @BusinessWrite
    @PutMapping("/regions/{id}")
    public Result<Void> updateRegion(@PathVariable Long id, @RequestBody RegionDraft draft) {
        if (!StringUtils.hasText(draft.name())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "片区名称不能为空");
        }
        int rows = jdbc.update(
                "UPDATE site_region SET name = ?, sort_order = ?, enabled = ?, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                draft.name().trim(),
                draft.sortOrder() == null ? 10 : draft.sortOrder(),
                draft.enabled() == null || draft.enabled(),
                id
        );
        if (rows == 0) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "片区不存在");
        }
        return Result.success();
    }

    @BusinessPermission("masterdata.manage")
    @BusinessWrite
    @PostMapping("/buildings")
    public Result<Long> createBuilding(@RequestBody BuildingDraft draft) {
        if (draft.regionId() == null || !StringUtils.hasText(draft.code()) || !StringUtils.hasText(draft.name())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "所属片区、楼栋编码和名称不能为空");
        }
        try {
            Long id = jdbc.queryForObject(
                    "INSERT INTO site_building (region_id, code, name, sort_order, enabled) VALUES (?, ?, ?, ?, ?) RETURNING id",
                    Long.class,
                    draft.regionId(),
                    draft.code().trim(),
                    draft.name().trim(),
                    draft.sortOrder() == null ? 10 : draft.sortOrder(),
                    draft.enabled() == null || draft.enabled()
            );
            return Result.success(id);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "楼栋编码已存在：" + draft.code().trim());
        }
    }

    @BusinessPermission("masterdata.manage")
    @BusinessWrite
    @Transactional
    @PutMapping("/buildings/{id}")
    public Result<Void> updateBuilding(@PathVariable Long id, @RequestBody BuildingDraft draft) {
        if (draft.regionId() == null || !StringUtils.hasText(draft.name())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "所属片区和楼栋名称不能为空");
        }
        BusinessDataScope scope = BusinessDataScope.current();
        if (scope.restricted()) {
            List<Long> bLocIds = jdbc.queryForList(
                    "SELECT id FROM placement_location WHERE deleted = 0 AND building_id = ?",
                    Long.class, id);
            if (bLocIds.isEmpty() || !scope.locationIds().containsAll(bLocIds)) {
                throw new BusinessException(ResultCode.FORBIDDEN, "无权修改权限范围外的楼栋");
            }
        }
        int rows = jdbc.update(
                "UPDATE site_building SET region_id = ?, name = ?, sort_order = ?, enabled = ?, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                draft.regionId(),
                draft.name().trim(),
                draft.sortOrder() == null ? 10 : draft.sortOrder(),
                draft.enabled() == null || draft.enabled(),
                id
        );
        if (rows == 0) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "楼栋不存在");
        }
        // 同步更新该楼栋下所有点位的区域归属与楼栋名
        jdbc.update(
                "UPDATE placement_location SET region_id = ?, building = ?, update_time = CURRENT_TIMESTAMP WHERE building_id = ?",
                draft.regionId(),
                draft.name().trim(),
                id
        );
        return Result.success();
    }
}

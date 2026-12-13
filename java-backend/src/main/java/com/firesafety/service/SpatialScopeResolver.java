package com.firesafety.service;

import com.firesafety.auth.BusinessDataScope;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 将可选的空间筛选条件（regionId / building / floor）解析为点位 ID 集合，
 * 并与当前请求授权的 {@link BusinessDataScope} 取交集。
 *
 * <p>片区仅作为界面与查询筛选维度，绝不放宽部门任职 × 楼栋的数据权限边界。
 */
@Service
public class SpatialScopeResolver {

    public static final SpatialScopeResolver NO_OP = new SpatialScopeResolver(null);

    private final NamedParameterJdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired
    public SpatialScopeResolver(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public BusinessDataScope resolve(Long regionId, String building, String floor) {
        BusinessDataScope authScope = BusinessDataScope.current();
        boolean hasFilter = regionId != null || StringUtils.hasText(building) || StringUtils.hasText(floor);
        if (!hasFilter) {
            return authScope;
        }
        if (authScope.restricted() && authScope.locationIds().isEmpty()) {
            return authScope;
        }

        StringBuilder sql = new StringBuilder("SELECT id FROM placement_location WHERE deleted = 0");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (regionId != null) {
            sql.append(" AND region_id = :regionId");
            params.addValue("regionId", regionId);
        }
        if (StringUtils.hasText(building)) {
            sql.append(" AND building = :building");
            params.addValue("building", building.trim());
        }
        if (StringUtils.hasText(floor)) {
            sql.append(" AND floor = :floor");
            params.addValue("floor", floor.trim());
        }

        List<Long> matched = jdbc.queryForList(sql.toString(), params, Long.class);
        if (!authScope.restricted()) {
            return new BusinessDataScope(true, matched);
        }
        Set<Long> allowed = new LinkedHashSet<>(authScope.locationIds());
        List<Long> intersected = matched.stream().filter(allowed::contains).toList();
        return new BusinessDataScope(true, intersected);
    }

    public List<Long> resolveLocationIds(Long regionId, String building, String floor) {
        BusinessDataScope effective = resolve(regionId, building, floor);
        return effective.restricted() ? effective.locationIds() : null;
    }

    public List<Long> resolveLocationIds(Long locationId, Long regionId, String building, String floor) {
        BusinessDataScope authScope = BusinessDataScope.current();
        if (locationId != null) {
            authScope.requireLocation(locationId);
        }
        BusinessDataScope effective = resolve(regionId, building, floor);
        if (locationId != null) {
            if (effective.restricted() && !effective.locationIds().contains(locationId)) {
                return List.of();
            }
            return List.of(locationId);
        }
        return effective.restricted() ? effective.locationIds() : null;
    }
}

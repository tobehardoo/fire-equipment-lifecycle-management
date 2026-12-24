package com.firesafety.controller;

import com.firesafety.auth.BusinessDataScope;
import com.firesafety.auth.BusinessPermission;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.service.SpatialScopeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 维保记录查询控制器（按器材所属点位执行空间与部门权限隔离）。
 */
@Tag(name = "维保记录")
@RestController
@RequestMapping("/api/maintenance-records")
public class MaintenanceRecordController {

    private final NamedParameterJdbcTemplate jdbc;
    private final SpatialScopeResolver spatialScope;

    public MaintenanceRecordController(NamedParameterJdbcTemplate jdbc, SpatialScopeResolver spatialScope) {
        this.jdbc = jdbc;
        this.spatialScope = spatialScope;
    }

    public record MaintenanceRecordView(
            Long id,
            Long itemId,
            String equipmentNo,
            String modelName,
            Long locationId,
            String locationName,
            Integer maintenanceType,
            LocalDateTime performedAt,
            String vendor,
            BigDecimal cost,
            LocalDate nextDueAt,
            Long operatorId,
            String operatorName
    ) {}

    public record MaintenanceSummary(long recordCount, BigDecimal totalCost) {}

    @Operation(summary = "分页查询维保记录")
    @BusinessPermission("equipment.view")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    @GetMapping("/page")
    public Result<PageResult<MaintenanceRecordView>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Integer maintenanceType,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.min(100L, Math.max(1L, size));
        BusinessDataScope scope = spatialScope.resolve(regionId, building, floor);
        if (scope.restricted() && scope.locationIds().isEmpty()) {
            return Result.success(PageResult.of(safeCurrent, safeSize, 0L, List.of()));
        }

        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = buildWhereClause(scope, maintenanceType, keyword, params);

        Long totalObj = jdbc.queryForObject("SELECT COUNT(*) " + FROM_CLAUSE + where, params, Long.class);
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L) {
            return Result.success(PageResult.of(safeCurrent, safeSize, 0L, List.of()));
        }

        params.addValue("limit", safeSize);
        params.addValue("offset", (safeCurrent - 1L) * safeSize);

        String sql = """
                SELECT m.id, m.item_id, i.equipment_no, em.name AS model_name,
                       i.location_id, l.name AS location_name, m.maintenance_type,
                       m.performed_at, m.vendor, m.cost, m.next_due_at, m.operator_id,
                       COALESCE(NULLIF(u.real_name, ''), u.username) AS operator_name
                """ + FROM_CLAUSE + where + " ORDER BY m.performed_at DESC, m.id DESC LIMIT :limit OFFSET :offset";

        List<MaintenanceRecordView> records = jdbc.query(sql, params, (rs, rowNum) -> {
            Timestamp ts = rs.getTimestamp("performed_at");
            java.sql.Date dueDate = rs.getDate("next_due_at");
            return new MaintenanceRecordView(
                    rs.getLong("id"),
                    rs.getLong("item_id"),
                    rs.getString("equipment_no"),
                    rs.getString("model_name"),
                    rs.getObject("location_id", Long.class),
                    rs.getString("location_name"),
                    rs.getObject("maintenance_type", Integer.class),
                    ts != null ? ts.toLocalDateTime() : null,
                    rs.getString("vendor"),
                    rs.getBigDecimal("cost"),
                    dueDate != null ? dueDate.toLocalDate() : null,
                    rs.getObject("operator_id", Long.class),
                    rs.getString("operator_name")
            );
        });
        return Result.success(PageResult.of(safeCurrent, safeSize, total, records));
    }

    @Operation(summary = "统计维保记录数与费用总额")
    @BusinessPermission("equipment.view")
    @GetMapping("/summary")
    public Result<MaintenanceSummary> summary(
            @RequestParam(required = false) Integer maintenanceType,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        BusinessDataScope scope = spatialScope.resolve(regionId, building, floor);
        if (scope.restricted() && scope.locationIds().isEmpty()) {
            return Result.success(new MaintenanceSummary(0L, BigDecimal.ZERO));
        }

        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = buildWhereClause(scope, maintenanceType, keyword, params);
        MaintenanceSummary summary = jdbc.queryForObject(
                "SELECT COUNT(*) AS cnt, COALESCE(SUM(m.cost), 0) AS total_cost " + FROM_CLAUSE + where,
                params,
                (rs, rowNum) -> new MaintenanceSummary(
                        rs.getLong("cnt"),
                        rs.getBigDecimal("total_cost") != null ? rs.getBigDecimal("total_cost") : BigDecimal.ZERO
                ));
        return Result.success(summary != null ? summary : new MaintenanceSummary(0L, BigDecimal.ZERO));
    }

    private static final String FROM_CLAUSE = """
            FROM maintenance_record m
            JOIN equipment_item i ON i.id = m.item_id AND i.deleted = 0
            LEFT JOIN equipment_model em ON em.id = i.model_id AND em.deleted = 0
            LEFT JOIN placement_location l ON l.id = i.location_id AND l.deleted = 0
            LEFT JOIN app_user u ON u.id = m.operator_id
            """;

    private static String buildWhereClause(
            BusinessDataScope scope,
            Integer maintenanceType,
            String keyword,
            MapSqlParameterSource params) {
        StringBuilder where = new StringBuilder(" WHERE m.deleted = 0");
        if (scope.restricted()) {
            where.append(" AND i.location_id IN (:locationIds)");
            params.addValue("locationIds", scope.locationIds());
        }
        if (maintenanceType != null) {
            where.append(" AND m.maintenance_type = :maintenanceType");
            params.addValue("maintenanceType", maintenanceType);
        }
        if (StringUtils.hasText(keyword)) {
            where.append(" AND (i.equipment_no ILIKE :kw OR em.name ILIKE :kw OR m.vendor ILIKE :kw)");
            params.addValue("kw", "%" + keyword.strip() + "%");
        }
        return where.toString();
    }
}

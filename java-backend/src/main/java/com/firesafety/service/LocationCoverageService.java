package com.firesafety.service;

import com.firesafety.common.enums.EquipmentCategoryEnum;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.LocationCoverageReport;
import com.firesafety.dto.LocationCoverageReport.Category;
import com.firesafety.dto.LocationCoverageReport.Coverage;
import com.firesafety.dto.LocationCoverageReport.Location;
import com.firesafety.dto.LocationCoverageReport.Requirement;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class LocationCoverageService {
    private static final List<Category> CATEGORIES = Arrays.stream(EquipmentCategoryEnum.values())
            .map(category -> new Category(category.name(), category.getLabel()))
            .toList();

    private final NamedParameterJdbcTemplate jdbc;

    public LocationCoverageService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A null scope permits all points. An empty scope permits none. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LocationCoverageReport report(List<Long> locationIds) {
        LocalDate today = LocalDate.now();
        List<Location> locations = locations(locationIds, today, true);
        return new LocationCoverageReport(today, CATEGORIES, locations);
    }

    List<Location> locations(List<Long> locationIds, LocalDate today, boolean includeStreak) {
        if (locationIds != null && locationIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource("inUse", EquipmentStatusEnum.IN_USE.getCode());
        if (locationIds != null) {
            params.addValue("locationIds", locationIds);
        }
        String scope = locationIds == null ? "" : " AND l.id IN (:locationIds)";
        var requirements = new HashMap<Long, Map<EquipmentCategoryEnum, Integer>>();
        jdbc.query("""
                SELECT r.location_id, r.category, r.required_count
                FROM location_coverage_requirement r
                JOIN placement_location l ON l.id = r.location_id AND l.deleted = 0
                WHERE TRUE
                """ + scope, params, result -> {
            EquipmentCategoryEnum category = EquipmentCategoryEnum.getByLabel(result.getString("category"));
            if (category != null) {
                requirements.computeIfAbsent(result.getLong("location_id"), ignored ->
                        new EnumMap<>(EquipmentCategoryEnum.class)).put(category, result.getInt("required_count"));
            }
        });
        var available = new HashMap<Long, Map<EquipmentCategoryEnum, Long>>();
        jdbc.query("""
                SELECT l.id AS location_id, m.category, COUNT(*) AS available_count
                FROM placement_location l
                JOIN equipment_item i ON i.location_id = l.id AND i.deleted = 0
                JOIN equipment_model m ON m.id = i.model_id AND m.deleted = 0
                WHERE l.deleted = 0 AND i.status = :inUse AND NOT i.inspection_hold
                """ + scope + " GROUP BY l.id, m.category", params, result -> {
            String storedCategory = result.getString("category");
            EquipmentCategoryEnum category = EquipmentCategoryEnum.getByLabel(
                    storedCategory == null ? null : storedCategory.strip());
            if (category != null) {
                available.computeIfAbsent(result.getLong("location_id"), ignored ->
                        new EnumMap<>(EquipmentCategoryEnum.class))
                        .merge(category, result.getLong("available_count"), Long::sum);
            }
        });
        Map<Long, Set<LocalDate>> gapDates = includeStreak ? snapshotGapDates(params, scope, today) : Map.of();
        return jdbc.query("""
                SELECT l.id, l.location_code, l.name, l.building, l.floor, l.area, l.category_required,
                       COALESCE(u.real_name, u.username) AS responsible_name
                FROM placement_location l
                LEFT JOIN app_user u ON u.id = l.responsible_user_id AND u.deleted = 0
                WHERE l.deleted = 0
                """ + scope + " ORDER BY l.building NULLS LAST, l.location_code", params, (result, row) -> {
            long id = result.getLong("id");
            List<Coverage> rows = breakdown(requirements.getOrDefault(id, Map.of()),
                    available.getOrDefault(id, Map.of()));
            long gap = rows.stream().mapToLong(Coverage::gapCount).sum();
            return new Location(id, result.getString("location_code"), result.getString("name"),
                    result.getString("building"), result.getString("floor"), result.getString("area"),
                    result.getString("responsible_name"), result.getString("category_required"),
                    rows.stream().mapToLong(Coverage::requiredCount).sum(),
                    rows.stream().mapToLong(Coverage::availableCount).sum(), gap,
                    gap > 0 && includeStreak ? gapDays(today, gapDates.getOrDefault(id, Set.of())) : 0, rows);
        });
    }

    private Map<Long, Set<LocalDate>> snapshotGapDates(MapSqlParameterSource params, String scope, LocalDate today) {
        params.addValue("today", today);
        var gapDates = new HashMap<Long, Set<LocalDate>>();
        jdbc.query("""
                SELECT s.location_id, s.snapshot_date
                FROM compliance_daily_snapshot s
                JOIN placement_location l ON l.id = s.location_id
                WHERE s.snapshot_date < :today AND s.gap_count > 0 AND l.deleted = 0
                """ + scope, params, result -> {
            gapDates.computeIfAbsent(result.getLong("location_id"), ignored -> new HashSet<>())
                    .add(result.getObject("snapshot_date", LocalDate.class));
        });
        return gapDates;
    }

    static List<Coverage> breakdown(Map<EquipmentCategoryEnum, Integer> requirements,
                                    Map<EquipmentCategoryEnum, Long> available) {
        return Arrays.stream(EquipmentCategoryEnum.values())
                .filter(requirements::containsKey)
                .map(category -> {
                    int required = requirements.get(category);
                    long count = available.getOrDefault(category, 0L);
                    return new Coverage(category.name(), required, count, Math.max(0L, required - count));
                })
                .toList();
    }

    static long gapDays(LocalDate today, Set<LocalDate> historicalGaps) {
        long days = 1;
        for (LocalDate date = today.minusDays(1); historicalGaps.contains(date); date = date.minusDays(1)) {
            days++;
        }
        return days;
    }

    @Transactional
    public void replaceRequirements(long locationId, List<Requirement> requirements) {
        if (requirements == null || requirements.size() > CATEGORIES.size()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写有效的点位应配清单");
        }
        var byCategory = new EnumMap<EquipmentCategoryEnum, Integer>(EquipmentCategoryEnum.class);
        for (Requirement entry : requirements) {
            EquipmentCategoryEnum category = entry == null ? null : EquipmentCategoryEnum.getByLabel(entry.category());
            if (category == null || entry.requiredCount() == null
                    || entry.requiredCount() < 1 || entry.requiredCount() > 9999) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "应配类别有效且台数须为 1 至 9999");
            }
            if (byCategory.putIfAbsent(category, entry.requiredCount()) != null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "同一器材类别只能填写一次");
            }
        }
        var location = new MapSqlParameterSource("locationId", locationId);
        if (jdbc.queryForList("SELECT id FROM placement_location WHERE id = :locationId AND deleted = 0 FOR UPDATE",
                location, Long.class).isEmpty()) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "点位不存在");
        }
        jdbc.update("DELETE FROM location_coverage_requirement WHERE location_id = :locationId", location);
        if (!byCategory.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO location_coverage_requirement (location_id, category, required_count)
                    VALUES (:locationId, :category, :requiredCount)
                    """, byCategory.entrySet().stream().map(entry -> new MapSqlParameterSource("locationId", locationId)
                    .addValue("category", entry.getKey().name()).addValue("requiredCount", entry.getValue()))
                    .toArray(MapSqlParameterSource[]::new));
        }
    }
}

package com.firesafety.service;

import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.enums.FacilityCategory;
import com.firesafety.common.exception.BusinessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

@Service
public class FacilityTopologyService {
    private static final String ACTIVE_LOCATION = "l.deleted = 0 AND NULLIF(BTRIM(l.building), '') IS NOT NULL";
    private static final String SYSTEMS = """
            SELECT s.id, s.location_id, l.building, s.code, s.name, s.category
            FROM facility_system s JOIN placement_location l ON l.id = s.location_id
            WHERE
            """ + ACTIVE_LOCATION;
    private static final String VALID_COVERAGE = """
            SELECT c.id AS circuit_id, c.code AS circuit_code, c.name AS circuit_name,
                   a.id AS area_id, a.code AS area_code, a.name AS area_name, a.floor, c.coverage_version
            FROM facility_circuit_coverage cc
            JOIN facility_circuit c ON c.id = cc.circuit_id AND c.system_id = cc.system_id
            JOIN facility_area a ON a.id = cc.area_id AND a.system_id = cc.system_id
            WHERE cc.system_id = :systemId
            """;
    private static final String COVERAGE_ORDER = " ORDER BY c.code, a.code, c.id, a.id";
    private static final int SELECTION_LIMIT = 1_000;
    private static final RowMapper<FacilitySystem> SYSTEM_ROW = (row, ignored) -> new FacilitySystem(row.getLong("id"),
            row.getLong("location_id"), row.getString("building"), row.getString("code"), row.getString("name"),
            row.getString("category"));
    private static final RowMapper<Circuit> CIRCUIT_ROW = (row, ignored) -> new Circuit(row.getLong("id"),
            row.getString("code"), row.getString("name"), row.getLong("coverage_version"));
    private static final RowMapper<Area> AREA_ROW = (row, ignored) -> new Area(row.getLong("id"),
            row.getString("code"), row.getString("name"), row.getString("floor"));
    private static final RowMapper<CoverageCandidate> COVERAGE_ROW = (row, ignored) -> new CoverageCandidate(
            row.getLong("circuit_id"), row.getString("circuit_code"), row.getString("circuit_name"),
            row.getLong("area_id"), row.getString("area_code"), row.getString("area_name"), row.getString("floor"),
            row.getLong("coverage_version"));

    private final NamedParameterJdbcTemplate jdbc;

    public FacilityTopologyService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Catalog catalog() {
        return catalog(null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Catalog catalog(List<Long> scopedLocationIds) {
        var scope = locationFilter(scopedLocationIds);
        var locations = jdbc.query("SELECT l.id, l.location_code, l.name, l.building FROM placement_location l WHERE "
                        + ACTIVE_LOCATION + scope.sql() + " ORDER BY l.building, l.location_code, l.id",
                scope.parameters(), (row, ignored) -> new Location(row.getLong("id"), row.getString("location_code"),
                        row.getString("name"), row.getString("building")));
        var systems = jdbc.query(SYSTEMS + scope.sql() + " ORDER BY l.building, s.code, s.id", scope.parameters(),
                SYSTEM_ROW);
        return new Catalog(locations, systems);
    }

    public List<BoardArea> areaCatalog() {
        return areaCatalog(null);
    }

    public List<BoardArea> areaCatalog(List<Long> scopedLocationIds) {
        var scope = locationFilter(scopedLocationIds);
        return jdbc.query("""
                SELECT a.id, a.system_id, a.code, a.name, a.floor, l.building
                FROM facility_area a JOIN facility_system s ON s.id = a.system_id
                JOIN placement_location l ON l.id = s.location_id
                WHERE
                """ + ACTIVE_LOCATION + scope.sql() + " ORDER BY l.building, a.system_id, a.code, a.id",
                scope.parameters(), (row, ignored) -> new BoardArea(row.getLong("id"), row.getLong("system_id"),
                        row.getString("building"), row.getString("code"), row.getString("name"), row.getString("floor")));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SystemDetail detail(long systemId) {
        FacilitySystem system = requireSystem(systemId);
        var parameters = Map.of("systemId", systemId);
        var circuits = jdbc.query("""
                SELECT id, code, name, coverage_version FROM facility_circuit
                WHERE system_id = :systemId ORDER BY code, id
                """, parameters, CIRCUIT_ROW);
        var areas = jdbc.query("""
                SELECT id, code, name, floor FROM facility_area WHERE system_id = :systemId ORDER BY code, id
                """, parameters, AREA_ROW);
        return new SystemDetail(system, circuits, areas, jdbc.query(VALID_COVERAGE + COVERAGE_ORDER, parameters, COVERAGE_ROW));
    }

    public FacilitySystem requireSystem(long systemId) {
        var system = requireOne(jdbc.query(SYSTEMS + " AND s.id = :systemId", Map.of("systemId", systemId),
                SYSTEM_ROW), "设施系统不存在");
        BusinessDataScope.current().requireLocation(system.locationId());
        return system;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<CoverageCandidate> candidates(long systemId, Collection<Long> circuitIds) {
        requireSystem(systemId);
        var selected = checkedIds(circuitIds, "回路编号必须有效且不能重复");
        if (selected.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请至少选择一条回路");
        }
        var parameters = Map.of("systemId", systemId, "circuitIds", selected);
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM facility_circuit WHERE system_id = :systemId AND id IN (:circuitIds)
                """, parameters, Long.class);
        if (count != selected.size()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "所选回路不属于该设施系统");
        }
        return jdbc.query(VALID_COVERAGE + " AND cc.circuit_id IN (:circuitIds)" + COVERAGE_ORDER, parameters, COVERAGE_ROW);
    }

    @Transactional
    public FacilitySystem createSystem(long locationId, String code, String name) {
        return createSystem(locationId, code, name, "other");
    }

    @Transactional
    public FacilitySystem createSystem(long locationId, String code, String name, String category) {
        BusinessDataScope.current().requireLocation(locationId);
        var parameters = label(code, name).addValue("locationId", locationId)
                .addValue("category", validCategory(category));
        var locations = jdbc.queryForList("SELECT l.id FROM placement_location l WHERE "
                + ACTIVE_LOCATION + " AND l.id = :locationId FOR UPDATE", parameters, Long.class);
        if (locations.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择标明楼栋的有效点位");
        }
        long id = uniqueCode(() -> jdbc.queryForObject("""
                INSERT INTO facility_system (location_id, code, name, category)
                VALUES (:locationId, :code, :name, :category) RETURNING id
                """, parameters, Long.class));
        return requireSystem(id);
    }

    @Transactional
    public FacilitySystem updateSystem(long systemId, String code, String name) {
        return updateSystem(systemId, code, name, null);
    }

    @Transactional
    public FacilitySystem updateSystem(long systemId, String code, String name, String category) {
        FacilitySystem before = requireSystem(systemId);
        var parameters = label(code, name).addValue("systemId", systemId)
                .addValue("category", validCategory(category == null ? before.category() : category));
        uniqueCode(() -> jdbc.update("UPDATE facility_system SET code = :code, name = :name, category = :category WHERE id = :systemId", parameters));
        return requireSystem(systemId);
    }

    private static String validCategory(String category) {
        if (FacilityCategory.fromCode(category) == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择有效的消防设施类别");
        }
        return category;
    }

    public Circuit createCircuit(long systemId, String code, String name) {
        requireSystem(systemId);
        var parameters = label(code, name).addValue("systemId", systemId);
        return uniqueCode(() -> jdbc.queryForObject("""
                INSERT INTO facility_circuit (system_id, code, name) VALUES (:systemId, :code, :name)
                RETURNING id, code, name, coverage_version
                """, parameters, CIRCUIT_ROW));
    }

    public Circuit updateCircuit(long systemId, long circuitId, String code, String name) {
        requireSystem(systemId);
        var parameters = label(code, name).addValue("systemId", systemId).addValue("circuitId", circuitId);
        return requireOne(uniqueCode(() -> jdbc.query("""
                UPDATE facility_circuit SET code = :code, name = :name WHERE id = :circuitId AND system_id = :systemId
                RETURNING id, code, name, coverage_version
                """, parameters, CIRCUIT_ROW)), "回路不存在");
    }

    public Area createArea(long systemId, String code, String name, String floor) {
        requireSystem(systemId);
        var parameters = label(code, name).addValue("systemId", systemId).addValue("floor", floor(floor));
        return uniqueCode(() -> jdbc.queryForObject("""
                INSERT INTO facility_area (system_id, code, name, floor) VALUES (:systemId, :code, :name, :floor)
                RETURNING id, code, name, floor
                """, parameters, AREA_ROW));
    }

    public Area updateArea(long systemId, long areaId, String code, String name, String floor) {
        requireSystem(systemId);
        var parameters = label(code, name).addValue("systemId", systemId).addValue("areaId", areaId)
                .addValue("floor", floor(floor));
        return requireOne(uniqueCode(() -> jdbc.query("""
                UPDATE facility_area SET code = :code, name = :name, floor = :floor
                WHERE id = :areaId AND system_id = :systemId RETURNING id, code, name, floor
                """, parameters, AREA_ROW)), "保护区域不存在");
    }

    @Transactional
    public Circuit replaceCoverage(long systemId, long circuitId, Collection<Long> areaIds, Long expectedVersion) {
        requireSystem(systemId);
        var selected = checkedIds(areaIds, "保护区域编号必须有效且不能重复");
        var parameters = new MapSqlParameterSource("systemId", systemId).addValue("circuitId", circuitId);
        Circuit locked = requireOne(jdbc.query("""
                SELECT id, code, name, coverage_version FROM facility_circuit
                WHERE id = :circuitId AND system_id = :systemId FOR UPDATE
                """, parameters, CIRCUIT_ROW), "回路不存在");
        Set<Long> current = new HashSet<>(jdbc.queryForList("""
                SELECT area_id FROM facility_circuit_coverage WHERE system_id = :systemId AND circuit_id = :circuitId
                """, parameters, Long.class));
        if (current.equals(selected)) {
            return locked;
        }
        if (expectedVersion != null && expectedVersion.longValue() != locked.coverageVersion()) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "覆盖关系已更新，请重新加载后修改");
        }
        if (!selected.isEmpty()) {
            parameters.addValue("areaIds", selected);
            Long count = jdbc.queryForObject("""
                    SELECT count(*) FROM facility_area WHERE system_id = :systemId AND id IN (:areaIds)
                    """, parameters, Long.class);
            if (count != selected.size()) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "所选保护区域不属于该设施系统");
            }
        }
        jdbc.update("DELETE FROM facility_circuit_coverage WHERE system_id = :systemId AND circuit_id = :circuitId", parameters);
        if (!selected.isEmpty()) {
            jdbc.update("""
                    INSERT INTO facility_circuit_coverage (system_id, circuit_id, area_id)
                    SELECT :systemId, :circuitId, id FROM facility_area WHERE system_id = :systemId AND id IN (:areaIds)
                    """, parameters);
        }
        return jdbc.queryForObject("""
                UPDATE facility_circuit SET coverage_version = coverage_version + 1
                WHERE id = :circuitId AND system_id = :systemId RETURNING id, code, name, coverage_version
                """, parameters, CIRCUIT_ROW);
    }

    private static ScopeFilter locationFilter(List<Long> scopedLocationIds) {
        if (scopedLocationIds != null) {
            if (scopedLocationIds.isEmpty()) {
                return new ScopeFilter(" AND FALSE", Map.of());
            }
            return new ScopeFilter(" AND l.id IN (:locationIds)", Map.of("locationIds", scopedLocationIds));
        }
        var scope = BusinessDataScope.current();
        if (!scope.restricted()) {
            return new ScopeFilter("", Map.of());
        }
        if (scope.locationIds().isEmpty()) {
            return new ScopeFilter(" AND FALSE", Map.of());
        }
        return new ScopeFilter(" AND l.id IN (:locationIds)", Map.of("locationIds", scope.locationIds()));
    }

    private static Set<Long> checkedIds(Collection<Long> ids, String message) {
        if (ids == null || ids.size() > SELECTION_LIMIT || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, message);
        }
        var unique = Set.copyOf(ids);
        if (unique.size() != ids.size()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, message);
        }
        return unique;
    }

    private static MapSqlParameterSource label(String code, String name) {
        return new MapSqlParameterSource("code", requiredText(code, 50, "编码"))
                .addValue("name", requiredText(name, 100, "名称"));
    }

    private static String floor(String value) {
        return value == null || value.isBlank() ? null : requiredText(value, 40, "楼层");
    }

    private static String requiredText(String value, int limit, String field) {
        String normalized = value == null ? "" : value.strip();
        if (normalized.isEmpty() || normalized.length() > limit) {
            throw new BusinessException(ResultCode.PARAM_ERROR, field + "不能为空，长度不能超过" + limit + "个字符");
        }
        return normalized;
    }

    private static <T> T requireOne(List<T> rows, String message) {
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, message);
        }
        return rows.get(0);
    }

    private static <T> T uniqueCode(Supplier<T> change) {
        try {
            return change.get();
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "同一档案范围内已存在该编码");
        }
    }

    private record ScopeFilter(String sql, Map<String, List<Long>> parameters) {
    }

    public record Location(long id, String code, String name, String building) {
    }

    public record FacilitySystem(long id, long locationId, String building, String code, String name, String category) {
    }

    public record Circuit(long id, String code, String name, long coverageVersion) {
    }

    public record Area(long id, String code, String name, String floor) {
    }

    public record BoardArea(long id, long systemId, String building, String code, String name, String floor) {
    }

    public record CoverageCandidate(long circuitId, String circuitCode, String circuitName, long areaId, String areaCode,
                                    String areaName, String floor, long coverageVersion) {
    }

    public record Catalog(List<Location> locations, List<FacilitySystem> systems) {
    }

    public record SystemDetail(FacilitySystem system, List<Circuit> circuits, List<Area> areas,
                               List<CoverageCandidate> coverage) {
    }
}

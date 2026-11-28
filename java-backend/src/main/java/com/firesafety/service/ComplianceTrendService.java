package com.firesafety.service;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.ComplianceTrendReport;
import com.firesafety.dto.ComplianceTrendReport.Day;
import com.firesafety.dto.LocationCoverageReport.Location;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;

@Service
public class ComplianceTrendService {
    private static final String DUE_INSPECTIONS = """
            WITH due AS (
                SELECT COALESCE(t.location_at_creation, i.location_id) AS location_id, t.status, t.handled_at,
                       EXISTS (SELECT 1 FROM inspection_record r
                               WHERE r.todo_id = t.id AND r.item_id = i.id AND r.deleted = 0
                               AND r.inspected_at < :nextDay) AS on_time
                FROM todo t
                JOIN equipment_item i ON i.id = t.item_id AND i.deleted = 0
                WHERE t.todo_type = 'INSPECTION' AND t.deleted = 0 AND t.due_date = :date
                  AND COALESCE(t.location_at_creation, i.location_id) IS NOT NULL
            )
            SELECT location_id, COUNT(*) AS due_count,
                   COUNT(*) FILTER (WHERE on_time) AS on_time_count
            FROM due
            WHERE status = 0 OR on_time OR handled_at >= :dayStart
            GROUP BY location_id
            """;
    private static final String OVERDUE_REMEDIATIONS = """
            SELECT r.location_id, COUNT(*) AS overdue_count
            FROM inspection_remediation r
            WHERE r.closed_at IS NULL AND r.due_date < :date AND r.location_id IS NOT NULL
            GROUP BY r.location_id
            """;
    private final NamedParameterJdbcTemplate jdbc;
    private final LocationCoverageService coverage;

    public ComplianceTrendService(NamedParameterJdbcTemplate jdbc, LocationCoverageService coverage) {
        this.jdbc = jdbc;
        this.coverage = coverage;
    }

    public ComplianceTrendReport history(int days, List<Long> locationIds) {
        if (days < 1 || days > 90) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "趋势日期范围为 1 至 90 天");
        }
        LocalDate through = LocalDate.now();
        LocalDate from = through.minusDays(days - 1L);
        if (locationIds != null && locationIds.isEmpty()) {
            return new ComplianceTrendReport(from, through, List.of());
        }
        var params = new MapSqlParameterSource("from", from).addValue("through", through);
        if (locationIds != null) {
            params.addValue("locationIds", locationIds);
        }
        String scope = locationIds == null ? "" : " AND s.location_id IN (:locationIds)";
        List<Day> points = jdbc.query("""
                SELECT s.snapshot_date, COUNT(*) AS captured_locations,
                       SUM(s.inspections_due) AS inspections_due,
                       SUM(s.inspections_on_time) AS inspections_on_time,
                       SUM(s.overdue_remediations) AS overdue_remediations,
                       SUM(s.gap_count) AS gap_count
                FROM compliance_daily_snapshot s
                JOIN placement_location l ON l.id = s.location_id AND l.deleted = 0
                WHERE s.snapshot_date BETWEEN :from AND :through
                """ + scope + " GROUP BY s.snapshot_date ORDER BY s.snapshot_date", params, (result, row) ->
                new Day(result.getObject("snapshot_date", LocalDate.class), result.getLong("captured_locations"),
                        result.getLong("inspections_due"), result.getLong("inspections_on_time"),
                        result.getLong("overdue_remediations"), result.getLong("gap_count")));
        return new ComplianceTrendReport(from, through, points);
    }

    @Scheduled(cron = "59 59 23 * * ?")
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void captureToday() {
        LocalDate date = LocalDate.now();
        List<Location> locations = coverage.locations(null, date, false);
        if (locations.isEmpty()) {
            return;
        }
        var dateParams = new MapSqlParameterSource("date", date)
                .addValue("dayStart", date.atStartOfDay())
                .addValue("nextDay", date.plusDays(1).atStartOfDay());
        var inspections = new HashMap<Long, InspectionCounts>();
        jdbc.query(DUE_INSPECTIONS, dateParams, result -> {
            inspections.put(result.getLong("location_id"),
                    new InspectionCounts(result.getLong("due_count"), result.getLong("on_time_count")));
        });
        var remediations = new HashMap<Long, Long>();
        jdbc.query(OVERDUE_REMEDIATIONS, dateParams, result -> {
            remediations.put(result.getLong("location_id"), result.getLong("overdue_count"));
        });

        jdbc.batchUpdate("""
                INSERT INTO compliance_daily_snapshot
                  (snapshot_date, location_id, inspections_due, inspections_on_time, overdue_remediations, gap_count)
                VALUES (:date, :locationId, :due, :onTime, :overdueRemediations, :gap)
                ON CONFLICT (snapshot_date, location_id) DO NOTHING
                """, locations.stream().map(location -> {
            long locationId = location.locationId();
            var counts = inspections.getOrDefault(locationId, InspectionCounts.EMPTY);
            return new MapSqlParameterSource("date", date)
                    .addValue("locationId", locationId)
                    .addValue("due", counts.due())
                    .addValue("onTime", counts.onTime())
                    .addValue("overdueRemediations", remediations.getOrDefault(locationId, 0L))
                    .addValue("gap", location.gapCount());
        }).toArray(MapSqlParameterSource[]::new));
    }

    private record InspectionCounts(long due, long onTime) {
        private static final InspectionCounts EMPTY = new InspectionCounts(0, 0);
    }
}

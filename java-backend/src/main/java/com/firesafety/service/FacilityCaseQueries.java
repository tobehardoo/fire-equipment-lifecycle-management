package com.firesafety.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.FacilityCase.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
class FacilityCaseQueries {
    private static final TypeReference<List<Long>> IDS = new TypeReference<>() {};
    private static final TypeReference<List<Candidate>> CANDIDATES = new TypeReference<>() {};
    private static final String PLAN_JOINS = """
            LEFT JOIN facility_case_plan p ON p.case_id = c.id AND p.version = c.latest_version
            LEFT JOIN LATERAL (
                SELECT previous.assignee_id, previous.assignee_name, previous.due_at
                FROM facility_case_plan previous
                WHERE previous.case_id = c.id AND previous.status = 'APPROVED'
                  AND (c.kind = 'FAULT' OR previous.executed_at IS NOT NULL)
                ORDER BY previous.version DESC LIMIT 1
            ) effective ON TRUE
            """;
    private static final String ASSIGNMENT_FIELDS = """
            COALESCE(effective.assignee_id,p.assignee_id) AS assignee_id,
            COALESCE(effective.assignee_name,p.assignee_name) AS assignee_name,
            COALESCE(effective.due_at,p.due_at) AS due_at
            """;
    private static final String SUMMARY_FIELDS = """
            c.*, COALESCE(p.status, 'UNSUBMITTED') AS approval_status,
            """ + ASSIGNMENT_FIELDS + """
            ,
            (SELECT count(*) FROM facility_case_impact i WHERE i.case_id = c.id AND i.status <> 'RESTORED') AS open_impacts
            """;
    private static final String SUMMARY_FROM = "FROM facility_case c\n" + PLAN_JOINS;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper json;
    private final FacilityTopologyService topology;

    FacilityCaseQueries(JdbcTemplate jdbc, ObjectMapper json, FacilityTopologyService topology) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.json = json;
        this.topology = topology;
    }

    PageResult<Summary> page(String building, String kind, String stage, long current, long size) {
        return page(building, kind, stage, current, size, null);
    }

    PageResult<Summary> page(String building, String kind, String stage, long current, long size,
                             List<Long> scopedLocationIds) {
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        if (effective != null && effective.isEmpty()) {
            return PageResult.of(current, size, 0L, List.of());
        }
        var params = new MapSqlParameterSource().addValue("building", building).addValue("kind", kind)
                .addValue("limit", size).addValue("offset", (current - 1) * size);
        String filters = " WHERE TRUE";
        if (effective != null) {
            filters += " AND c.scope_location_id IN (:locations)";
            params.addValue("locations", effective);
        }
        if (building != null) {
            filters += " AND c.building = :building";
        }
        if (kind != null) {
            filters += " AND c.kind = :kind";
        }
        if (stage != null) {
            filters += switch (stage) {
                case "INTAKE" -> " AND c.status = 'REPORTED'";
                case "PLAN" -> """
                         AND (c.status = 'OPEN' OR (c.status = 'ACTIVE'
                         AND NOT EXISTS (SELECT 1 FROM facility_case_plan phase_plan
                           WHERE phase_plan.case_id = c.id AND phase_plan.version = c.latest_version
                           AND phase_plan.status = 'APPROVED')))
                        """;
                case "WORK" -> """
                         AND c.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM facility_case_impact phase_impact
                           WHERE phase_impact.case_id = c.id
                           AND phase_impact.status IN ('ACTIVE', 'REINSPECTION_FAILED'))
                        """;
                case "RESTORE" -> """
                         AND (c.status IN ('CLOSED', 'CANCELLED') OR (c.status = 'ACTIVE'
                         AND (EXISTS (SELECT 1 FROM facility_case_impact phase_impact
                           WHERE phase_impact.case_id = c.id AND phase_impact.status = 'REINSPECTION_PASSED')
                         OR NOT EXISTS (SELECT 1 FROM facility_case_impact phase_impact
                           WHERE phase_impact.case_id = c.id AND phase_impact.status <> 'RESTORED'))))
                        """;
                default -> throw new IllegalArgumentException("Unknown facility stage");
            };
        }
        Long total = named.queryForObject("SELECT count(*) FROM facility_case c" + filters, params, Long.class);
        List<Summary> rows = named.query("SELECT " + SUMMARY_FIELDS + SUMMARY_FROM + filters
                + " ORDER BY c.reported_at DESC, c.id DESC LIMIT :limit OFFSET :offset", params,
                (row, index) -> summary(row));
        return PageResult.of(current, size, total, rows);
    }

    CaseRow find(long id, boolean lock) {
        if (lock) {
            // Read related rows in a fresh statement after any previous writer releases the case lock.
            Long location = jdbc.query("SELECT scope_location_id FROM facility_case WHERE id = ? FOR UPDATE",
                    result -> result.next() ? result.getLong(1) : null, id);
            if (location == null) {
                throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "设施处置记录不存在");
            }
            BusinessDataScope.current().requireLocation(location);
        }
        List<CaseRow> rows = jdbc.query("SELECT " + SUMMARY_FIELDS + SUMMARY_FROM + " WHERE c.id = ?",
                (row, index) -> new CaseRow(summary(row),
                        read(row.getString("circuit_ids"), IDS), read(row.getString("candidates"), CANDIDATES),
                        row.getString("replay_digest"), evidence(row)), id);
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "设施处置记录不存在");
        }
        CaseRow item = rows.get(0);
        BusinessDataScope.current().requireLocation(item.summary().scopeLocationId());
        return item;
    }

    Long replayId(long facilityId, String eventKey) {
        List<Long> rows = jdbc.queryForList("SELECT id FROM facility_case WHERE facility_id = ? AND replay_key = ?",
                Long.class, facilityId, eventKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    List<Impact> impacts(long id) {
        return jdbc.query("SELECT * FROM facility_case_impact WHERE case_id = ? ORDER BY id", (row, index) ->
                new Impact(row.getLong("id"), row.getLong("circuit_id"), row.getString("circuit_code"),
                        row.getString("circuit_name"), row.getLong("area_id"), row.getString("area_code"),
                        row.getString("area_name"), row.getString("floor"), row.getLong("coverage_version"),
                        row.getString("status"), time(row, "activated_at"), row.getObject("tested_by", Long.class),
                        time(row, "tested_at"), row.getObject("restored_by", Long.class), time(row, "restored_at")), id);
    }

    List<Version> versions(long id) {
        return jdbc.query("SELECT * FROM facility_case_plan WHERE case_id = ? ORDER BY version DESC", (row, index) ->
                new Version(row.getInt("version"), row.getString("status"), read(row.getString("impacts"), CANDIDATES),
                        time(row, "window_start"), time(row, "window_end"), row.getLong("assignee_id"),
                        row.getString("assignee_name"), row.getString("measures"), time(row, "due_at"),
                        time(row, "submitted_at"), row.getLong("submitted_by"), time(row, "approved_at"),
                        row.getObject("approved_by", Long.class), row.getString("decision_note"), time(row, "executed_at")), id);
    }

    List<Event> events(long id) {
        return jdbc.query("SELECT * FROM facility_case_event WHERE case_id = ? ORDER BY id", (row, index) ->
                new Event(row.getLong("id"), row.getString("event_type"), row.getLong("actor_id"),
                        row.getString("actor_name"), time(row, "occurred_at"), row.getString("note"),
                        read(row.getString("detail"), new TypeReference<JsonNode>() {})), id);
    }

    List<Attachment> attachments(long id) {
        return jdbc.query("""
                SELECT a.id, a.file_name, a.media_type, octet_length(a.content) AS file_size, a.digest, a.event_id
                FROM facility_case_attachment a JOIN facility_case_event e ON e.id = a.event_id
                WHERE e.case_id = ? ORDER BY a.id
                """, (row, index) -> new Attachment(row.getLong("id"), row.getString("file_name"),
                row.getString("media_type"), row.getLong("file_size"), row.getString("digest"), row.getLong("event_id")), id);
    }

    List<FacilityCaseService.ArchivedAttachment> attachmentBytes(long id, Long attachmentId) {
        String sql = """
                SELECT a.id, a.file_name, a.media_type, a.content
                FROM facility_case_attachment a JOIN facility_case_event e ON e.id = a.event_id
                WHERE e.case_id = ?
                """ + (attachmentId == null ? " ORDER BY a.id" : " AND a.id = ?");
        Object[] args = attachmentId == null ? new Object[]{id} : new Object[]{id, attachmentId};
        return jdbc.query(sql, (row, index) -> new FacilityCaseService.ArchivedAttachment(row.getLong("id"),
                row.getString("file_name"), row.getString("media_type"), row.getBytes("content")), args);
    }

    Map<String, Long> stageCounts(String building, String kind, List<Long> scopedLocationIds) {
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        if (effective != null && effective.isEmpty()) {
            return Map.of("INTAKE", 0L, "PLAN", 0L, "WORK", 0L, "RESTORE", 0L);
        }
        var params = new MapSqlParameterSource().addValue("building", building).addValue("kind", kind);
        String filters = " WHERE TRUE";
        if (effective != null) {
            filters += " AND c.scope_location_id IN (:locations)";
            params.addValue("locations", effective);
        }
        if (building != null) {
            filters += " AND c.building = :building";
        }
        if (kind != null) {
            filters += " AND c.kind = :kind";
        }
        return named.queryForObject("""
                SELECT
                  COUNT(*) FILTER (WHERE c.status = 'REPORTED') AS intake_count,
                  COUNT(*) FILTER (WHERE c.status = 'OPEN' OR (c.status = 'ACTIVE'
                    AND NOT EXISTS (SELECT 1 FROM facility_case_plan phase_plan
                      WHERE phase_plan.case_id = c.id AND phase_plan.version = c.latest_version
                      AND phase_plan.status = 'APPROVED'))) AS plan_count,
                  COUNT(*) FILTER (WHERE c.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM facility_case_impact phase_impact
                    WHERE phase_impact.case_id = c.id
                    AND phase_impact.status IN ('ACTIVE', 'REINSPECTION_FAILED'))) AS work_count,
                  COUNT(*) FILTER (WHERE c.status IN ('CLOSED', 'CANCELLED') OR (c.status = 'ACTIVE'
                    AND (EXISTS (SELECT 1 FROM facility_case_impact phase_impact
                      WHERE phase_impact.case_id = c.id AND phase_impact.status = 'REINSPECTION_PASSED')
                    OR NOT EXISTS (SELECT 1 FROM facility_case_impact phase_impact
                      WHERE phase_impact.case_id = c.id AND phase_impact.status <> 'RESTORED')))) AS restore_count
                FROM facility_case c
                """ + filters, params, (rs, idx) -> Map.of(
                "INTAKE", rs.getLong("intake_count"),
                "PLAN", rs.getLong("plan_count"),
                "WORK", rs.getLong("work_count"),
                "RESTORE", rs.getLong("restore_count")));
    }

    List<BoardArea> board(String building, Long areaId) {
        return board(building, areaId, null);
    }

    List<BoardArea> board(String building, Long areaId, List<Long> scopedLocationIds) {
        var areas = topology.areaCatalog(scopedLocationIds).stream()
                .filter(area -> building == null || area.building().equals(building))
                .filter(area -> areaId == null || area.id() == areaId).toList();
        if (areas.isEmpty()) {
            return List.of();
        }
        Map<Long, List<BoardSource>> sources = new HashMap<>();
        var params = new MapSqlParameterSource("areas", areas.stream().map(FacilityTopologyService.BoardArea::id).toList());
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        String locationScope = "";
        if (effective != null) {
            if (effective.isEmpty()) {
                return List.of();
            }
            params.addValue("allowed", effective);
            locationScope = " AND c.scope_location_id IN (:allowed)";
        }
        named.query("""
                SELECT i.*, c.summary, c.kind, c.source, COALESCE(p.status,'UNSUBMITTED') AS approval_status,
                """ + ASSIGNMENT_FIELDS + """
                FROM facility_case_impact i JOIN facility_case c ON c.id = i.case_id
                """ + PLAN_JOINS + """
                WHERE c.status = 'ACTIVE' AND i.area_id IN (:areas)
                """ + locationScope + " ORDER BY i.activated_at, i.id", params, row -> {
            var source = new BoardSource(row.getLong("case_id"), row.getString("summary"), row.getString("kind"), row.getString("source"),
                    row.getString("approval_status"), row.getObject("assignee_id", Long.class),
                    row.getString("assignee_name"), time(row, "due_at"), row.getLong("id"), row.getLong("circuit_id"),
                    row.getString("circuit_code"), row.getString("circuit_name"), row.getString("status"),
                    time(row, "activated_at"), time(row, "restored_at"));
            sources.computeIfAbsent(row.getLong("area_id"), ignored -> new java.util.ArrayList<>()).add(source);
        });
        return areas.stream().map(area -> {
            var list = sources.getOrDefault(area.id(), List.of());
            long open = FacilityCaseRules.openImpactCount(list.stream().map(BoardSource::status).toList());
            return new BoardArea(area.id(), area.code(), area.name(), area.building(), area.floor(),
                    open == 0 ? "NO_ACTIVE_IMPACT" : "AFFECTED", open, List.copyOf(list));
        }).toList();
    }

    String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("无法序列化设施处置记录", failure);
        }
    }

    private <T> T read(String source, TypeReference<T> type) {
        try {
            return json.readValue(source, type);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("无法读取设施处置记录", failure);
        }
    }

    private Summary summary(ResultSet row) throws SQLException {
        return new Summary(row.getLong("id"), row.getString("kind"), row.getString("source"), row.getString("status"),
                row.getLong("facility_id"), row.getLong("scope_location_id"), row.getString("facility_code"),
                row.getString("facility_name"), row.getString("building"), row.getString("summary"),
                time(row, "occurred_at"), time(row, "reported_at"), row.getLong("reported_by"),
                row.getString("reporter_name"), time(row, "verified_at"), time(row, "actual_started_at"),
                time(row, "closed_at"), row.getInt("latest_version"), row.getString("approval_status"),
                row.getObject("assignee_id", Long.class), row.getString("assignee_name"), time(row, "due_at"),
                row.getLong("open_impacts"));
    }

    private Evidence evidence(ResultSet row) throws SQLException {
        Long user = row.getObject("closed_by", Long.class);
        return user == null ? null : new Evidence(time(row, "closed_at"), user, row.getString("closed_by_name"));
    }

    private static LocalDateTime time(ResultSet row, String field) throws SQLException {
        return row.getObject(field, LocalDateTime.class);
    }

    record CaseRow(Summary summary, List<Long> circuitIds, List<Candidate> candidates, String replayDigest,
                   Evidence evidence) {
    }
}

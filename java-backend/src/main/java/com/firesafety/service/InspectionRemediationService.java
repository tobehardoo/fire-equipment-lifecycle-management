package com.firesafety.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.firesafety.auth.BusinessAudit;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.auth.BusinessScopeDirectory;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRemediation;
import com.firesafety.dto.MaintenanceFinishRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.InspectionRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.firesafety.dto.InspectionRemediation.Disposition;
import static com.firesafety.dto.InspectionRemediation.Status;

@Service
public class InspectionRemediationService {
    private static final String FROM_CASES = """
            FROM inspection_remediation r
            JOIN equipment_item i ON i.id = r.item_id
            JOIN inspection_record ins ON ins.id = r.inspection_id
            LEFT JOIN placement_location loc ON loc.id = r.location_id
            LEFT JOIN app_user reporter ON reporter.id = ins.inspector_id
            LEFT JOIN app_user assignee ON assignee.id = r.assignee_id
            WHERE i.deleted = 0
            """;
    private static final String CASE_FIELDS = """
            SELECT r.id, r.item_id, i.equipment_no, r.inspection_id, r.location_id, loc.name AS location_name,
                   ins.anomaly_desc, ins.inspector_id,
                   COALESCE(NULLIF(reporter.real_name, ''), reporter.username) AS reporter_name,
                   r.status, r.disposition, r.assignee_id,
                   COALESCE(NULLIF(assignee.real_name, ''), assignee.username) AS assignee_name,
                   r.due_date, r.opened_at, r.closed_at
            """;
    private static final RowMapper<InspectionRemediation.Summary> CASE_MAPPER = (rs, rowNumber) -> {
        var disposition = rs.getString("disposition");
        return new InspectionRemediation.Summary(rs.getLong("id"), rs.getLong("item_id"),
                rs.getString("equipment_no"), rs.getLong("inspection_id"), rs.getObject("location_id", Long.class),
                rs.getString("location_name"), rs.getString("anomaly_desc"), rs.getObject("inspector_id", Long.class),
                rs.getString("reporter_name"), Status.valueOf(rs.getString("status")),
                disposition == null ? null : Disposition.valueOf(disposition),
                rs.getObject("assignee_id", Long.class), rs.getString("assignee_name"),
                rs.getObject("due_date", LocalDate.class), rs.getObject("opened_at", LocalDateTime.class),
                rs.getObject("closed_at", LocalDateTime.class));
    };

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final EquipmentItemService items;
    private final LifecycleEventService history;
    private final BusinessScopeDirectory scopes;

    public InspectionRemediationService(JdbcTemplate jdbc, EquipmentItemService items, LifecycleEventService history,
                                       BusinessScopeDirectory scopes) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.items = items;
        this.history = history;
        this.scopes = scopes;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long register(EquipmentItem item, InspectionRecord inspection, InspectionEvidence evidence) {
        LocalDateTime occurredAt = inspection.getInspectedAt();
        item.setLastInspectionAt(occurredAt);
        items.holdForInspectionRemediation(item);
        long id = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO inspection_remediation
                    (item_id, inspection_id, location_id, status, opened_at, due_date)
                VALUES (?, ?, ?, 'REPORTED', ?, ?) RETURNING id
                """, Long.class, item.getId(), inspection.getId(), item.getLocationId(),
                occurredAt, occurredAt.toLocalDate()));
        Long eventId = history.recordRemediation(item.getId(), id, LifecycleEventTypeEnum.REMEDIATION_REPORTED,
                item.currentStatus(), item.currentStatus(), inspection.getInspectorId(),
                Map.of("inspectionId", inspection.getId(), "anomalyDesc", inspection.getAnomalyDesc()));
        saveEvidence(id, eventId, evidence);
        return id;
    }

    public PageResult<InspectionRemediation.Summary> page(long current, long size, Boolean open,
                                                          boolean overdue, Long itemId) {
        return page(current, size, open, overdue, itemId, null, null);
    }

    public PageResult<InspectionRemediation.Summary> page(long current, long size, Boolean open,
            boolean overdue, Long itemId, Long inspectionId, List<InspectionRemediation.Status> status) {
        return page(current, size, open, overdue, itemId, inspectionId, status, null);
    }

    public PageResult<InspectionRemediation.Summary> page(long current, long size, Boolean open,
            boolean overdue, Long itemId, Long inspectionId, List<InspectionRemediation.Status> status,
            List<Long> scopedLocationIds) {
        long pageSize = Math.max(1, Math.min(100, size));
        long pageNumber = Math.max(1, current);
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        var params = new MapSqlParameterSource();
        StringBuilder where = new StringBuilder(FROM_CASES);
        if (effective != null) {
            if (effective.isEmpty()) {
                return PageResult.of(pageNumber, pageSize, 0L, List.of());
            }
            where.append(" AND r.location_id IN (:locationIds)");
            params.addValue("locationIds", effective);
        }
        if (itemId != null) {
            where.append(" AND r.item_id = :itemId");
            params.addValue("itemId", itemId);
        }
        if (inspectionId != null) {
            where.append(" AND r.inspection_id = :inspectionId");
            params.addValue("inspectionId", inspectionId);
        }
        if (status != null && !status.isEmpty()) {
            where.append(" AND r.status IN (:statuses)");
            params.addValue("statuses", status.stream().map(Enum::name).toList());
        }
        if (overdue || Boolean.TRUE.equals(open)) {
            where.append(" AND r.closed_at IS NULL");
        } else if (Boolean.FALSE.equals(open)) {
            where.append(" AND r.closed_at IS NOT NULL");
        }
        if (overdue) {
            where.append(" AND r.due_date < :today");
            params.addValue("today", LocalDate.now());
        }
        long count = Objects.requireNonNull(named.queryForObject("SELECT COUNT(*) " + where, params, Long.class));
        if (pageNumber - 1 > count / pageSize) {
            return PageResult.of(pageNumber, pageSize, count, List.of());
        }
        params.addValue("limit", pageSize).addValue("offset", (pageNumber - 1) * pageSize);
        return PageResult.of(pageNumber, pageSize, count, named.query(CASE_FIELDS + where
                + " ORDER BY r.closed_at NULLS FIRST, r.due_date, r.id DESC LIMIT :limit OFFSET :offset",
                params, CASE_MAPPER));
    }

    public InspectionRemediation.Detail detail(long id) {
        var row = find(id);
        BusinessDataScope.current().requireLocation(row.locationId());
        var events = jdbc.query("""
                SELECT e.id, e.event_type, e.operator_id, e.occurred_at, e.detail, photo.id AS evidence_id,
                       COALESCE(NULLIF(u.real_name, ''), u.username) AS operator_name
                FROM lifecycle_event e
                LEFT JOIN app_user u ON u.id = e.operator_id
                LEFT JOIN inspection_remediation_evidence photo ON photo.event_id = e.id
                WHERE e.related_type = 'INSPECTION_REMEDIATION' AND e.related_id = ? AND e.item_id = ?
                ORDER BY e.occurred_at, e.id
                """, (rs, rowNumber) -> new InspectionRemediation.Event(rs.getLong("id"),
                rs.getString("event_type"), rs.getObject("operator_id", Long.class),
                rs.getString("operator_name"), rs.getObject("occurred_at", LocalDateTime.class),
                rs.getString("detail"), rs.getObject("evidence_id", Long.class)), id, row.itemId());
        return new InspectionRemediation.Detail(row, events);
    }

    public InspectionEvidence evidence(long id, long evidenceId) {
        var row = find(id);
        BusinessDataScope.current().requireLocation(row.locationId());
        return jdbc.query("""
                SELECT content_type, content FROM inspection_remediation_evidence
                WHERE remediation_id = ? AND id = ?
                """, (rs, rowNumber) -> new InspectionEvidence(rs.getString("content_type"), rs.getBytes("content")),
                id, evidenceId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ResultCode.NOT_FOUND, "整改照片不存在"));
    }

    public List<InspectionRemediation.Assignee> assignees(long id) {
        var row = find(id);
        BusinessDataScope.current().requireLocation(row.locationId());
        return assigneesAt(row.locationId());
    }

    private List<InspectionRemediation.Assignee> assigneesAt(Long locationId) {
        return scopes.assignees("remediation.work", locationId).stream()
                .map(user -> new InspectionRemediation.Assignee(user.id(), user.name())).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public InspectionRemediation.Summary assign(long id, InspectionRemediation.Assignment request, Long operator) {
        String note = requiredNote(request.note());
        if (request.disposition() == null || request.assigneeId() == null || request.dueDate() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择处置方式、责任人和完成期限");
        }
        if (request.dueDate().isBefore(LocalDate.now())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "完成期限不能早于当天");
        }
        var locked = lock(id, Status.REPORTED, Status.ASSIGNED);
        var assignee = assigneesAt(locked.remediation().locationId()).stream()
                .filter(candidate -> candidate.id().equals(request.assigneeId())).findFirst()
                .orElseThrow(() -> new BusinessException(ResultCode.PARAM_ERROR, "责任人无权处理当前点位，或账号已停用"));
        var before = locked.item().currentStatus();
        if (request.disposition() == Disposition.MAINTENANCE) {
            items.startRemediationMaintenance(locked.item(), note);
        }
        jdbc.update("""
                UPDATE inspection_remediation
                SET status = 'ASSIGNED', disposition = ?, assignee_id = ?, due_date = ? WHERE id = ?
                """, request.disposition().name(), request.assigneeId(), request.dueDate(), id);
        record(locked, LifecycleEventTypeEnum.REMEDIATION_ASSIGNED, before, operator,
                Map.of("disposition", request.disposition().name(), "assigneeId", assignee.id(), "assigneeName", assignee.name(),
                        "dueDate", request.dueDate().toString(), "note", note), null);
        return find(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public InspectionRemediation.Summary submitWork(long id, InspectionRemediation.Work request, Long operator) {
        String note = requiredNote(request.note());
        var evidence = InspectionEvidence.decode(request.photoBase64());
        var locked = lock(id, Status.ASSIGNED);
        if (!Objects.equals(locked.remediation().assigneeId(), operator) || operator == null) {
            throw new BusinessException(ResultCode.FORBIDDEN, "请由指派的责任人提交整改结果");
        }
        if (locked.remediation().disposition() == Disposition.SCRAP) {
            throw new BusinessException("请由安全员确认转入报废流程");
        }
        var before = locked.item().currentStatus();
        if (locked.remediation().disposition() == Disposition.MAINTENANCE) {
            var maintenance = new MaintenanceFinishRequest();
            if (request.maintenanceType() == null || request.maintenanceType() < 1 || request.maintenanceType() > 4) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "请选择维保类型");
            }
            String vendor = request.vendor();
            if (vendor == null || vendor.isBlank() || vendor.codePointCount(0, vendor.length()) > 100) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "请填写不超过 100 个字符的维保执行方");
            }
            if (request.cost() != null && (request.cost().signum() < 0 || request.cost().scale() > 2
                    || request.cost().compareTo(new BigDecimal("100000000")) >= 0)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "维保费用应为非负金额，最多两位小数");
            }
            maintenance.setMaintenanceType(request.maintenanceType());
            maintenance.setVendor(vendor.strip());
            maintenance.setCost(request.cost());
            maintenance.setOperatorId(operator);
            items.finishRemediationMaintenance(locked.item(), maintenance);
        }
        jdbc.update("UPDATE inspection_remediation SET status = 'REVIEW' WHERE id = ?", id);
        record(locked, LifecycleEventTypeEnum.REMEDIATION_RECTIFIED, before, operator, Map.of("note", note), evidence);
        return find(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public InspectionRemediation.Summary review(long id, InspectionRemediation.Review request, Long operator) {
        String note = requiredNote(request.note());
        if (request.passed() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择复验结论");
        }
        var evidence = InspectionEvidence.decode(request.photoBase64());
        var locked = lock(id, Status.REVIEW);
        Long lastRectifier = jdbc.query("""
                SELECT operator_id FROM lifecycle_event
                WHERE related_type = 'INSPECTION_REMEDIATION' AND related_id = ? AND event_type = ?
                ORDER BY occurred_at DESC, id DESC LIMIT 1
                """, (rs, rowNum) -> rs.getObject("operator_id", Long.class),
                id, LifecycleEventTypeEnum.REMEDIATION_RECTIFIED.name()).stream().findFirst().orElse(null);
        if (operator != null && Objects.equals(lastRectifier, operator)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "整改复核须由整改提交人以外的人员执行（职责分离）");
        }
        var before = locked.item().currentStatus();
        if (request.passed()) {
            items.releaseAfterReinspection(locked.item());
            close(id, Status.RESOLVED);
        } else {
            jdbc.update("UPDATE inspection_remediation SET status = 'ASSIGNED' WHERE id = ?", id);
        }
        record(locked, LifecycleEventTypeEnum.REMEDIATION_REVIEWED, before, operator,
                Map.of("passed", request.passed(), "note", note), evidence);
        return find(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public InspectionRemediation.Summary referToScrap(long id, InspectionRemediation.Work request, Long operator) {
        String note = requiredNote(request.note());
        var evidence = InspectionEvidence.decode(request.photoBase64());
        var locked = lock(id, Status.ASSIGNED);
        if (locked.remediation().disposition() != Disposition.SCRAP) {
            throw new BusinessException("当前整改未选择报批报废");
        }
        var before = locked.item().currentStatus();
        items.referRemediationToScrap(locked.item(), note, operator);
        close(id, Status.REFERRED_SCRAP);
        record(locked, LifecycleEventTypeEnum.REMEDIATION_REFERRED, before, operator, Map.of("note", note), evidence);
        return find(id);
    }

    private InspectionRemediation.Summary find(long id) {
        return jdbc.query(CASE_FIELDS + FROM_CASES + " AND r.id = ?", CASE_MAPPER, id).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ResultCode.NOT_FOUND, "整改记录不存在"));
    }

    private LockedCase lock(long id, Status... allowed) {
        var row = find(id);
        var scope = BusinessDataScope.current();
        scope.requireLocation(row.locationId());
        EquipmentItem item = items.getOne(new LambdaQueryWrapper<EquipmentItem>()
                .eq(EquipmentItem::getId, row.itemId()).last("FOR UPDATE"));
        if (item == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "关联器材不存在");
        }
        scope.requireLocation(item.getLocationId());
        var current = find(id);
        if (!List.of(allowed).contains(current.status()) || !item.hasInspectionHold()) {
            throw new BusinessException("当前整改阶段不能执行此操作，请刷新后查看最新状态");
        }
        BusinessAudit.linkEquipment(row.itemId());
        return new LockedCase(current, item);
    }

    private void record(LockedCase locked, LifecycleEventTypeEnum event, EquipmentStatusEnum before, Long operator,
                        Map<String, Object> detail, InspectionEvidence evidence) {
        long id = locked.remediation().id();
        var eventId = history.recordRemediation(locked.item().getId(), id, event, before,
                locked.item().currentStatus(), operator, detail);
        saveEvidence(id, eventId, evidence);
    }

    private void saveEvidence(long remediationId, Long eventId, InspectionEvidence evidence) {
        if (evidence != null) {
            jdbc.update("""
                    INSERT INTO inspection_remediation_evidence (remediation_id, event_id, content_type, content)
                    VALUES (?, ?, ?, ?)
                    """, remediationId, eventId, evidence.contentType(), evidence.content());
        }
    }

    private void close(long id, Status status) {
        jdbc.update("UPDATE inspection_remediation SET status = ?, closed_at = ? WHERE id = ?",
                status.name(), LocalDateTime.now(), id);
    }

    private String requiredNote(String value) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > 500) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "必须填写处置说明，最多 500 个字符");
        }
        return value.strip();
    }

    private record LockedCase(InspectionRemediation.Summary remediation, EquipmentItem item) {
    }
}

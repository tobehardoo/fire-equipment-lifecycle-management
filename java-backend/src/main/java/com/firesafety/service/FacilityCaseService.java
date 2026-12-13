package com.firesafety.service;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessAuthority;
import com.firesafety.auth.BusinessScopeDirectory;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.FacilityCase.*;
import com.firesafety.service.FacilityCaseQueries.CaseRow;
import com.firesafety.service.FacilityTopologyService.CoverageCandidate;
import com.firesafety.service.FacilityTopologyService.FacilitySystem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class FacilityCaseService {
    private static final int MAX_SELECTIONS = 200;
    private static final int MAX_CASE_ATTACHMENTS = 12;
    private static final int MAX_ATTACHMENT_BYTES = 2 * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final FacilityCaseQueries records;
    private final FacilityTopologyService topology;
    private final BusinessScopeDirectory scopes;

    public FacilityCaseService(JdbcTemplate jdbc, FacilityCaseQueries records, FacilityTopologyService topology,
                               BusinessScopeDirectory scopes) {
        this.jdbc = jdbc;
        this.records = records;
        this.topology = topology;
        this.scopes = scopes;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<Summary> page(String building, String kind, long current, long size) {
        return page(building, kind, null, current, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<Summary> page(String building, String kind, String stage, long current, long size) {
        return page(building, kind, stage, current, size, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<Summary> page(String building, String kind, String stage, long current, long size,
                                    List<Long> scopedLocationIds) {
        String selectedKind = optional(kind, 12);
        if (selectedKind != null && !Set.of("FAULT", "PLANNED").contains(selectedKind)) {
            throw invalid("请选择有效的停用类型");
        }
        String selectedStage = optional(stage, 16);
        if (selectedStage != null && !Set.of("INTAKE", "PLAN", "WORK", "RESTORE").contains(selectedStage)) {
            throw invalid("请选择有效的处置阶段");
        }
        return records.page(optional(building, 100), selectedKind, selectedStage, Math.max(1, Math.min(10_000, current)),
                Math.max(1, Math.min(100, size)), scopedLocationIds);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Long> stageCounts(String building, String kind, List<Long> scopedLocationIds) {
        String selectedKind = optional(kind, 12);
        if (selectedKind != null && !Set.of("FAULT", "PLANNED").contains(selectedKind)) {
            throw invalid("请选择有效的停用类型");
        }
        return records.stageCounts(optional(building, 100), selectedKind, scopedLocationIds);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<BoardArea> board(String building, Long areaId) {
        return board(building, areaId, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<BoardArea> board(String building, Long areaId, List<Long> scopedLocationIds) {
        return records.board(optional(building, 100), areaId, scopedLocationIds);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(long id) {
        return detail(records.find(id, false));
    }

    public List<Assignee> assignees(long facilityId) {
        return assigneesAt(topology.requireSystem(facilityId).locationId());
    }

    @Transactional
    public Detail report(FaultRequest request, boolean simulation, long actor) {
        long facilityId = positive(request.facilityId(), "请选择消防设施系统");
        FacilitySystem system = topology.requireSystem(facilityId);
        var circuits = ids(request.circuitIds(), "请选择故障回路").stream().sorted().toList();
        String summary = required(request.summary(), 500, "请填写故障说明");
        String key = simulation ? required(request.eventKey(), 128, "请填写模拟事件编号") : null;
        if (key != null && !key.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw invalid("模拟事件编号可使用字母、数字、点、下划线、短线与冒号");
        }
        LocalDateTime supplied = request.occurredAt();
        if (supplied != null && supplied.isAfter(now())) {
            throw invalid("故障发生时间不得晚于当前时间");
        }
        String hash = simulation ? digest(records.write(List.of(circuits, summary,
                supplied == null ? "" : supplied.toString())).getBytes(StandardCharsets.UTF_8)) : null;
        Long replay = key == null ? null : records.replayId(facilityId, key);
        if (replay != null) {
            return replay(replay, hash);
        }

        var candidates = candidates(facilityId, circuits);
        var at = now();
        LocalDateTime occurredAt = supplied == null ? at : supplied;
        Long id = insertCase(system, "FAULT", simulation ? "SIMULATION" : "MANUAL", "REPORTED", summary,
                occurredAt, at, actor, circuits, candidates, key, hash);
        if (id == null) {
            return replay(Objects.requireNonNull(records.replayId(facilityId, key)), hash);
        }
        var info = new LinkedHashMap<String, Object>();
        info.put("source", simulation ? "SIMULATION" : "MANUAL");
        info.put("occurredAt", occurredAt);
        info.put("circuitIds", circuits);
        if (key != null) {
            info.put("eventKey", key);
        }
        event(id, "FAULT_REPORTED", actor, at, summary, info);
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail planned(PlannedRequest request, long actor) {
        long facilityId = positive(request.facilityId(), "请选择消防设施系统");
        FacilitySystem system = topology.requireSystem(facilityId);
        var circuits = ids(request.circuitIds(), "请选择计划停用回路");
        var coverage = candidates(facilityId, circuits);
        if (!new HashSet<>(coverage.stream().map(Candidate::circuitId).toList()).containsAll(circuits)) {
            throw invalid("请先为计划停用的每条回路登记保护区域");
        }
        String summary = required(request.summary(), 500, "请填写计划停用说明");
        var plan = new PlanRequest(null, request.windowStart(), request.windowEnd(), request.assigneeId(),
                request.measures(), request.dueAt(), null);
        LocalDateTime at = now();
        validatePlan("PLANNED", plan, at);
        Long id = Objects.requireNonNull(insertCase(system, "PLANNED", "SCHEDULED", "OPEN", summary, null,
                at, actor, circuits, coverage, null, null));
        createPlan(records.find(id, false).summary(), plan, coverage, actor, at);
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail verify(long id, VerifyRequest request, long actor) {
        CaseRow item = lock(id, "REPORTED");
        requireKind(item.summary(), "FAULT");
        var coverage = candidates(item.summary().facilityId(), item.circuitIds());
        var selected = select(request.impacts(), coverage);
        LocalDateTime at = now();
        jdbc.update("""
                UPDATE facility_case SET status = 'ACTIVE', verified_at = ?, actual_started_at = occurred_at,
                    candidates = CAST(? AS jsonb) WHERE id = ?
                """, at, records.write(coverage), id);
        activate(id, selected, item.summary().occurredAt());
        event(id, "IMPACT_VERIFIED", actor, at, optional(request.note(), 1000), Map.of("impacts", selected));
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail plan(long id, PlanRequest request, long actor) {
        Summary summary = lock(id, "OPEN", "ACTIVE").summary();
        LocalDateTime at = now();
        validatePlan(summary.kind(), request, at);
        var current = records.impacts(id);
        List<Candidate> chosen;
        if ("FAULT".equals(summary.kind())) {
            var verified = current.stream().map(Impact::coverage).toList();
            chosen = request.impacts() == null || request.impacts().isEmpty() ? verified : select(request.impacts(), verified);
        } else {
            var choices = request.impacts();
            if (choices == null || choices.isEmpty()) {
                throw invalid("请选择本次停用方案的影响范围");
            }
            List<Long> circuits = choices.stream().map(choice -> choice == null ? null : choice.circuitId())
                    .distinct().toList();
            var registered = candidates(summary.facilityId(), ids(circuits, "请选择计划停用回路"));
            chosen = select(choices, includeActiveCoverage(registered, current));
            requireNoRestoredSources(chosen, current);
        }
        Set<ImpactKey> chosenKeys = new HashSet<>(chosen.stream().map(this::key).toList());
        if (current.stream().anyMatch(item -> !"RESTORED".equals(item.status()) && !chosenKeys.contains(key(item.coverage())))) {
            throw invalid("现有尚未恢复的影响必须保留在方案范围内");
        }
        createPlan(summary, request, chosen, actor, at);
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail approve(long id, DecisionRequest request, long actor) {
        Summary summary = lock(id, "OPEN", "ACTIVE").summary();
        if (request.version() == null || request.version() != summary.latestVersion()
                || !"PENDING".equals(summary.approvalStatus()) || request.approved() == null) {
            throw new BusinessException("请选择当前待审批方案并明确审批结论");
        }
        String note = request.approved() ? optional(request.note(), 1000)
                : required(request.note(), 1000, "请填写驳回原因");
        LocalDateTime at = now();
        String status = request.approved() ? "APPROVED" : "REJECTED";
        jdbc.update("""
                UPDATE facility_case_plan SET status = ?, approved_at = ?, approved_by = ?, decision_note = ?
                WHERE case_id = ? AND version = ?
                """, status, at, actor, note, id, request.version());
        event(id, "PLAN_" + status, actor, at, note, Map.of("version", request.version()));
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail execute(long id, ExecutionRequest request, long actor) {
        Summary summary = lock(id, "OPEN", "ACTIVE").summary();
        requireKind(summary, "PLANNED");
        Version version = latest(summary);
        if (request.version() == null || version.version() != request.version()) {
            throw new BusinessException("执行前请确认当前方案版本已获批");
        }
        if (version.executedAt() != null) {
            return detail(records.find(id, false));
        }
        LocalDateTime at = now();
        FacilityCaseRules.requireExecution(request.version(), summary.latestVersion(), version.status(),
                version.windowStart(), version.windowEnd(), at);
        var current = records.impacts(id);
        requireNoRestoredSources(version.impacts(), current);
        var activatedBefore = new HashSet<>(current.stream().map(impact -> key(impact.coverage())).toList());
        var impacts = version.impacts().stream().filter(candidate -> !activatedBefore.contains(key(candidate))).toList();
        activate(id, impacts, at);
        jdbc.update("UPDATE facility_case_plan SET executed_at = ? WHERE case_id = ? AND version = ?", at, id, version.version());
        jdbc.update("UPDATE facility_case SET status = 'ACTIVE', actual_started_at = COALESCE(actual_started_at, ?) WHERE id = ?", at, id);
        event(id, "PLAN_EXECUTED", actor, at, optional(request.note(), 1000),
                Map.of("version", version.version(), "impacts", impacts));
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail cancel(long id, NoteRequest request, long actor) {
        Summary summary = lock(id, "OPEN", "ACTIVE").summary();
        requireKind(summary, "PLANNED");
        Version version = latest(summary);
        boolean initiallyOpen = "OPEN".equals(summary.status());
        if (!initiallyOpen && !awaitingExecution(version)) {
            throw invalid("仅可取消尚未执行的计划版本");
        }
        String note = required(request.note(), 1000, "请填写取消原因");
        LocalDateTime at = now();
        if (initiallyOpen) {
            jdbc.update("UPDATE facility_case SET status = 'CANCELLED', closed_at = ? WHERE id = ?", at, id);
        } else {
            jdbc.update("UPDATE facility_case_plan SET status = 'CANCELLED' WHERE case_id = ? AND version = ?", id, version.version());
        }
        event(id, "PLAN_CANCELLED", actor, at, note, Map.of("version", summary.latestVersion()));
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail work(long id, WorkRequest request, long actor) {
        Summary summary = lock(id, "ACTIVE").summary();
        Version plan = effective(summary, records.versions(id));
        if (plan == null || plan.assigneeId() != actor) {
            throw new BusinessException(ResultCode.FORBIDDEN, "请由当前获批方案的处置人提交复验记录");
        }
        if (request.passed() == null) {
            throw invalid("请选择复验结果");
        }
        String note = required(request.note(), 1000, "请填写处置与复验记录");
        var selection = chosenImpacts(id, request.impactIds());
        if (selection.stream().anyMatch(impact -> "RESTORED".equals(impact.status()))) {
            throw new BusinessException("已恢复的影响不可再提交复验");
        }
        UploadedAttachment attachment = attachment(id, request);
        LocalDateTime at = now();
        String status = request.passed() ? "REINSPECTION_PASSED" : "REINSPECTION_FAILED";
        for (Impact impact : selection) {
            jdbc.update("UPDATE facility_case_impact SET status = ?, tested_by = ?, tested_at = ? WHERE id = ?",
                    status, actor, at, impact.id());
        }
        long event = event(id, status, actor, at, note, Map.of("impactIds", request.impactIds(), "version", plan.version()));
        if (attachment != null) {
            jdbc.update("""
                    INSERT INTO facility_case_attachment(event_id,file_name,media_type,digest,content)
                    VALUES (?,?,?,?,?)
                    """, event, attachment.name(), attachment.mediaType(), digest(attachment.content()), attachment.content());
        }
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail restore(long id, RestoreRequest request, long actor) {
        lock(id, "ACTIVE");
        var selected = chosenImpacts(id, request.impactIds());
        for (Impact impact : selected) {
            if (!"REINSPECTION_PASSED".equals(impact.status())) {
                throw new BusinessException("只有通过复验的影响才可确认恢复");
            }
            FacilityCaseRules.requireIndependentConfirmation(actor, impact.testedBy());
        }
        LocalDateTime at = now();
        for (Impact impact : selected) {
            jdbc.update("UPDATE facility_case_impact SET status = 'RESTORED', restored_by = ?, restored_at = ? WHERE id = ?",
                    actor, at, impact.id());
        }
        event(id, "IMPACT_RESTORED", actor, at, optional(request.note(), 1000), Map.of("impactIds", request.impactIds()));
        return detail(records.find(id, false));
    }

    @Transactional
    public Detail close(long id, NoteRequest request, long actor) {
        Summary summary = lock(id, "ACTIVE").summary();
        var versions = records.versions(id);
        if (!canClose(summary, versions)) {
            throw new BusinessException("还有未解除的影响或待处理的审批，暂不能结案");
        }
        LocalDateTime at = now();
        jdbc.update("UPDATE facility_case SET status = 'CLOSED', closed_at = ?, closed_by = ?, closed_by_name = ? WHERE id = ?",
                at, actor, actorName(actor), id);
        event(id, "CASE_CLOSED", actor, at, optional(request.note(), 1000), Map.of());
        CaseRow closed = records.find(id, false);
        var evidence = new Archive(closed.summary(), closed.candidates(), records.impacts(id), versions,
                records.events(id), closed.evidence(), records.attachments(id));
        jdbc.update("UPDATE facility_case SET archive = CAST(? AS jsonb) WHERE id = ?", records.write(evidence), id);
        return detail(closed);
    }

    @Transactional(readOnly = true)
    public String archive(long id) {
        requireArchived(id);
        return jdbc.queryForObject("SELECT archive::text FROM facility_case WHERE id = ?", String.class, id);
    }

    @Transactional(readOnly = true)
    public List<ArchivedAttachment> archiveAttachments(long id) {
        requireArchived(id);
        return records.attachmentBytes(id, null);
    }

    @Transactional(readOnly = true)
    public ArchivedAttachment attachment(long id, long attachmentId) {
        records.find(id, false);
        return records.attachmentBytes(id, attachmentId).stream().findFirst().orElseThrow(() ->
                new BusinessException(ResultCode.DATA_NOT_EXISTS, "设施处置附件不存在"));
    }

    private void requireArchived(long id) {
        if (records.find(id, false).evidence() == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "结案后可取得证据包");
        }
    }

    private Detail replay(long id, String expectedDigest) {
        CaseRow row = records.find(id, false);
        if (!Objects.equals(row.replayDigest(), expectedDigest)) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "此模拟事件编号已用于另一组数据");
        }
        return detail(row);
    }

    private Long insertCase(FacilitySystem system, String kind, String source, String status, String summary,
                            LocalDateTime occurredAt, LocalDateTime at, long actor, List<Long> circuits,
                            List<Candidate> candidates, String replayKey, String replayDigest) {
        return jdbc.query("""
                INSERT INTO facility_case(facility_id,scope_location_id,facility_code,facility_name,building,
                    kind,source,status,summary,occurred_at,reported_at,reported_by,reporter_name,
                    circuit_ids,candidates,replay_key,replay_digest)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?)
                ON CONFLICT (facility_id,replay_key) DO NOTHING RETURNING id
                """, result -> result.next() ? result.getLong(1) : null, system.id(), system.locationId(), system.code(),
                system.name(), system.building(), kind, source, status, summary, occurredAt, at, actor, actorName(actor),
                records.write(circuits), records.write(candidates), replayKey, replayDigest);
    }

    private CaseRow lock(long id, String... allowed) {
        CaseRow row = records.find(id, true);
        if (!List.of(allowed).contains(row.summary().status())) {
            throw new BusinessException("当前处置状态不允许执行此操作，请刷新后查看");
        }
        return row;
    }

    private void requireKind(Summary summary, String kind) {
        if (!kind.equals(summary.kind())) {
            throw invalid("当前停用类型不支持此操作");
        }
    }

    private void createPlan(Summary item, PlanRequest request, List<Candidate> selected, long actor, LocalDateTime at) {
        long assigneeId = positive(request.assigneeId(), "请选择设施处置责任人");
        Assignee assignee = assigneesAt(item.scopeLocationId()).stream().filter(entry -> entry.id() == assigneeId)
                .findFirst().orElseThrow(() -> invalid("责任人无此楼栋的处置权限"));
        int version = item.latestVersion() + 1;
        jdbc.update("""
                INSERT INTO facility_case_plan(case_id,version,status,impacts,window_start,window_end,
                    assignee_id,assignee_name,measures,due_at,submitted_at,submitted_by)
                VALUES (?,?,'PENDING',CAST(? AS jsonb),?,?,?,?,?,?,?,?)
                """, item.id(), version, records.write(selected), request.windowStart(), request.windowEnd(), assignee.id(),
                assignee.name(), request.measures().strip(), request.dueAt(), at, actor);
        jdbc.update("UPDATE facility_case SET latest_version = ? WHERE id = ?", version, item.id());
        event(item.id(), "PLAN_SUBMITTED", actor, at, optional(request.note(), 1000), Map.of("version", version));
    }

    private void validatePlan(String kind, PlanRequest request, LocalDateTime at) {
        if (request.dueAt() == null) {
            throw invalid("请填写处置期限");
        }
        required(request.measures(), 2000, "请填写临时措施和处置安排");
        if ("PLANNED".equals(kind)) {
            if (request.windowStart() == null || request.windowEnd() == null
                    || !request.windowEnd().isAfter(request.windowStart()) || !request.windowEnd().isAfter(at)) {
                throw invalid("请选择结束时间晚于开始时间和当前时间的停用窗口");
            }
        } else if (request.windowStart() != null || request.windowEnd() != null) {
            throw invalid("故障处置请填写期限，计划停用才使用预计时间窗");
        }
    }

    private List<Assignee> assigneesAt(long locationId) {
        return scopes.assignees("facility.work", locationId).stream()
                .map(user -> new Assignee(user.id(), user.name(), user.role())).toList();
    }

    private Version latest(Summary summary) {
        return records.versions(summary.id()).stream().findFirst().orElseThrow(() ->
                new BusinessException("请先提交停用方案"));
    }

    private Version effective(Summary summary, List<Version> versions) {
        return versions.stream().filter(version -> "APPROVED".equals(version.status()))
                .filter(version -> "FAULT".equals(summary.kind()) || version.executedAt() != null)
                .findFirst().orElse(null);
    }

    private boolean canClose(Summary summary, List<Version> versions) {
        return summary.openImpactCount() == 0 && !"PENDING".equals(summary.approvalStatus())
                && !("PLANNED".equals(summary.kind()) && !versions.isEmpty() && awaitingExecution(versions.get(0)))
                && effective(summary, versions) != null;
    }

    private boolean awaitingExecution(Version version) {
        return version.executedAt() == null && List.of("PENDING", "APPROVED").contains(version.status());
    }

    private long event(long id, String type, long actor, LocalDateTime at, String note, Map<String, ?> data) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO facility_case_event(case_id,event_type,actor_id,actor_name,occurred_at,note,detail)
                VALUES (?,?,?,?,?,?,CAST(? AS jsonb)) RETURNING id
                """, Long.class, id, type, actor, actorName(actor), at, note, records.write(data)));
    }

    private String actorName(long actor) {
        return jdbc.queryForObject("SELECT COALESCE(real_name,username) FROM app_user WHERE id = ? AND deleted = 0 AND status = 1",
                String.class, actor);
    }

    private Detail detail(CaseRow row) {
        Summary summary = row.summary();
        var impacts = records.impacts(summary.id());
        var versions = records.versions(summary.id());
        List<Candidate> current = row.candidates();
        if ("REPORTED".equals(summary.status())) {
            current = candidates(summary.facilityId(), row.circuitIds());
        } else if ("PLANNED".equals(summary.kind()) && List.of("OPEN", "ACTIVE").contains(summary.status())) {
            var restored = restoredKeys(impacts);
            current = includeActiveCoverage(topology.detail(summary.facilityId()).coverage().stream()
                    .map(this::candidate).toList(), impacts).stream().filter(item -> !restored.contains(key(item))).toList();
        }
        return new Detail(summary, current, impacts, versions, records.events(summary.id()), row.evidence(),
                records.attachments(summary.id()), allowed(summary, impacts, versions));
    }

    private List<String> allowed(Summary summary, List<Impact> impacts, List<Version> versions) {
        var actor = BusinessActor.current();
        if (actor == null || actor.id() == null) {
            return List.of();
        }
        var result = new ArrayList<String>();
        boolean planned = "PLANNED".equals(summary.kind());
        boolean active = "ACTIVE".equals(summary.status());
        boolean open = "OPEN".equals(summary.status());
        if ("REPORTED".equals(summary.status())) {
            result.add("VERIFY");
        }
        if (active || open) {
            result.add("PLAN");
            if ("PENDING".equals(summary.approvalStatus())) {
                result.add("APPROVE");
            }
            if (planned && "APPROVED".equals(summary.approvalStatus()) && versions.get(0).executedAt() == null) {
                result.add("EXECUTE");
            }
            if (planned && (open || (!versions.isEmpty() && awaitingExecution(versions.get(0))))) {
                result.add("CANCEL");
            }
            if (active && impacts.stream().anyMatch(impact -> "REINSPECTION_PASSED".equals(impact.status())
                    && !Objects.equals(impact.testedBy(), actor.id()))) {
                result.add("RESTORE");
            }
            if (active && canClose(summary, versions)) {
                result.add("CLOSE");
            }
        }
        Version assignment = active ? effective(summary, versions) : null;
        if (assignment != null && summary.openImpactCount() > 0 && assignment.assigneeId() == actor.id()) {
            result.add("WORK");
        }
        return result.stream().filter(action -> BusinessAuthority.current().allows(
                "facility." + (action.equals("CANCEL") ? "execute" : action.toLowerCase(Locale.ROOT)),
                summary.scopeLocationId())).toList();
    }

    private void activate(long id, List<Candidate> impacts, LocalDateTime at) {
        for (Candidate candidate : impacts) {
            jdbc.update("""
                    INSERT INTO facility_case_impact(case_id,circuit_id,area_id,circuit_code,circuit_name,
                        area_code,area_name,floor,coverage_version,status,activated_at)
                    VALUES (?,?,?,?,?,?,?,?,?,'ACTIVE',?) ON CONFLICT (case_id,circuit_id,area_id) DO NOTHING
                    """, id, candidate.circuitId(), candidate.areaId(), candidate.circuitCode(), candidate.circuitName(),
                    candidate.areaCode(), candidate.areaName(), candidate.floor(), candidate.coverageVersion(), at);
        }
    }

    private List<Impact> chosenImpacts(long id, List<Long> requested) {
        Set<Long> selection = new HashSet<>(ids(requested, "请选择要处理的影响"));
        var selected = records.impacts(id).stream().filter(item -> selection.contains(item.id())).toList();
        if (selected.size() != selection.size()) {
            throw invalid("所选影响不属于此设施处置记录");
        }
        return selected;
    }

    private List<Candidate> candidates(long facilityId, List<Long> circuits) {
        return topology.candidates(facilityId, circuits).stream().map(this::candidate).toList();
    }

    private Candidate candidate(CoverageCandidate coverage) {
        return new Candidate(coverage.circuitId(), coverage.circuitCode(), coverage.circuitName(), coverage.areaId(),
                coverage.areaCode(), coverage.areaName(), coverage.floor(), coverage.coverageVersion());
    }

    private List<Candidate> includeActiveCoverage(List<Candidate> registered, List<Impact> impacts) {
        Map<ImpactKey, Candidate> byKey = new LinkedHashMap<>();
        registered.forEach(candidate -> byKey.put(key(candidate), candidate));
        impacts.stream().filter(impact -> !"RESTORED".equals(impact.status())).map(Impact::coverage)
                .forEach(candidate -> byKey.put(key(candidate), candidate));
        return List.copyOf(byKey.values());
    }

    private Set<ImpactKey> restoredKeys(List<Impact> impacts) {
        return new HashSet<>(impacts.stream().filter(impact -> "RESTORED".equals(impact.status()))
                .map(Impact::coverage).map(this::key).toList());
    }

    private void requireNoRestoredSources(List<Candidate> selection, List<Impact> impacts) {
        var restored = restoredKeys(impacts);
        if (selection.stream().map(this::key).anyMatch(restored::contains)) {
            throw invalid("已恢复的影响需要新建停用事项");
        }
    }

    private List<Candidate> select(List<Selection> selection, List<Candidate> available) {
        if (selection == null || selection.isEmpty() || selection.size() > MAX_SELECTIONS) {
            throw invalid("请选择至少一项且不超过 200 项影响");
        }
        Map<ImpactKey, Candidate> byKey = new HashMap<>();
        available.forEach(candidate -> byKey.put(key(candidate), candidate));
        List<Candidate> selected = new ArrayList<>();
        for (Selection choice : selection) {
            if (choice == null || choice.circuitId() == null || choice.areaId() == null) {
                throw invalid("回路和保护区域均需填写");
            }
            var candidate = byKey.remove(new ImpactKey(choice.circuitId(), choice.areaId()));
            if (candidate == null || (choice.coverageVersion() != null && choice.coverageVersion() != candidate.coverageVersion())) {
                throw invalid("覆盖关系已更新、超出候选范围或重复，请刷新后核实");
            }
            selected.add(candidate);
        }
        return List.copyOf(selected);
    }

    private ImpactKey key(Candidate candidate) {
        return new ImpactKey(candidate.circuitId(), candidate.areaId());
    }

    private UploadedAttachment attachment(long id, WorkRequest request) {
        if (!StringUtils.hasText(request.attachmentBase64())) {
            if (StringUtils.hasText(request.attachmentName()) || StringUtils.hasText(request.contentType())) {
                throw invalid("附件名称与内容必须同时提供");
            }
            return null;
        }
        String filename = required(request.attachmentName(), 160, "请填写附件名称");
        if (filename.indexOf('/') >= 0 || filename.indexOf('\\') >= 0 || filename.equals(".") || filename.equals("..")
                || filename.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("附件名称不能包含目录");
        }
        if (records.attachments(id).size() >= MAX_CASE_ATTACHMENTS) {
            throw invalid("每次设施处置最多可存 12 个附件");
        }
        String encoded = request.attachmentBase64();
        if (encoded.length() > 4 * ((MAX_ATTACHMENT_BYTES + 2) / 3)) {
            throw invalid("附件大小最多 2 MB");
        }
        byte[] data;
        try {
            data = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException invalidBase64) {
            throw invalid("附件内容编码不正确");
        }
        if (data.length == 0 || data.length > MAX_ATTACHMENT_BYTES) {
            throw invalid("附件大小最多 2 MB");
        }
        boolean pdf = data.length >= 5 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F' && data[4] == '-';
        String type = pdf ? "application/pdf" : InspectionEvidence.decode(encoded).contentType();
        if (!type.equals(request.contentType())) {
            throw invalid("附件类型须与 JPEG、PNG 或 PDF 文件内容一致");
        }
        return new UploadedAttachment(filename, type, data);
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("无法计算证据摘要", unavailable);
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static List<Long> ids(List<Long> values, String message) {
        if (values == null || values.isEmpty() || values.size() > MAX_SELECTIONS || values.stream()
                .anyMatch(id -> id == null || id <= 0) || new HashSet<>(values).size() != values.size()) {
            throw invalid(message);
        }
        return List.copyOf(values);
    }

    private static long positive(Long value, String message) {
        if (value == null || value <= 0) {
            throw invalid(message);
        }
        return value;
    }

    private static String required(String value, int max, String absent) {
        String plain = optional(value, max);
        if (plain == null) {
            throw invalid(absent);
        }
        return plain;
    }

    private static String optional(String value, int max) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String plain = value.strip();
        if (plain.codePointCount(0, plain.length()) > max || plain.codePoints().anyMatch(code ->
                Character.isISOControl(code) && code != '\t' && code != '\n' && code != '\r')) {
            throw invalid("文本过长或含无效字符");
        }
        return plain;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR, message);
    }

    private record ImpactKey(long circuitId, long areaId) {
    }

    private record UploadedAttachment(String name, String mediaType, byte[] content) {
    }

    public record ArchivedAttachment(long id, String name, String mediaType, byte[] content) {
    }
}

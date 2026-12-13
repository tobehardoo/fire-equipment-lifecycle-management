package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessMemberRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.FacilityCase.*;
import com.firesafety.service.FacilityCaseService;
import com.firesafety.service.SpatialScopeResolver;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/facility-cases")
public class FacilityCaseController {
    private final FacilityCaseService cases;
    private final SpatialScopeResolver spatialScope;

    public FacilityCaseController(FacilityCaseService cases, SpatialScopeResolver spatialScope) {
        this.cases = cases;
        this.spatialScope = spatialScope;
    }

    @BusinessPermission("facility.view")
    @GetMapping
    @BusinessMemberRead
    public Result<PageResult<Summary>> page(@RequestParam(required = false) String building,
                                            @RequestParam(required = false) String kind,
                                            @RequestParam(required = false) String stage,
                                            @RequestParam(required = false) Long regionId,
                                            @RequestParam(required = false) String floor,
                                            @RequestParam(defaultValue = "1") long current,
                                            @RequestParam(defaultValue = "20") long size) {
        var scoped = spatialScope.resolveLocationIds(regionId, null, floor);
        return Result.success(cases.page(building, kind, stage, current, size, scoped));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/stage-counts")
    @BusinessMemberRead
    public Result<Map<String, Long>> stageCounts(@RequestParam(required = false) String building,
                                                 @RequestParam(required = false) String kind,
                                                 @RequestParam(required = false) Long regionId,
                                                 @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, null, floor);
        return Result.success(cases.stageCounts(building, kind, scoped));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/board")
    @BusinessMemberRead
    public Result<List<BoardArea>> board(@RequestParam(required = false) String building,
                                        @RequestParam(required = false) Long areaId,
                                        @RequestParam(required = false) Long regionId,
                                        @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, null, floor);
        return Result.success(cases.board(building, areaId, scoped));
    }

    @BusinessPermission("facility.plan")
    @GetMapping("/assignees")
    @BusinessMemberRead
    public Result<List<Assignee>> assignees(@RequestParam long facilityId) {
        return Result.success(cases.assignees(facilityId));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/{id}")
    @BusinessMemberRead
    public Result<Detail> detail(@PathVariable long id) {
        return Result.success(cases.detail(id));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/{id}/attachments/{attachmentId}")
    @BusinessMemberRead
    public ResponseEntity<byte[]> attachment(@PathVariable long id, @PathVariable long attachmentId) {
        var attachment = cases.attachment(id, attachmentId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(attachment.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(attachment.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(attachment.content());
    }

    @BusinessPermission("facility.report")
    @PostMapping("/faults")
    @BusinessWrite({"safety_officer", "inspector"})
    public Result<Detail> report(@RequestBody FaultRequest request) {
        return Result.success(cases.report(request, false, actorId()));
    }

    @BusinessPermission("facility.replay")
    @PostMapping("/replay")
    @BusinessWrite("safety_officer")
    public Result<Detail> replay(@RequestBody FaultRequest request) {
        return Result.success(cases.report(request, true, actorId()));
    }

    @BusinessPermission("facility.plan")
    @PostMapping("/planned")
    @BusinessWrite("safety_officer")
    public Result<Detail> planned(@RequestBody PlannedRequest request) {
        return Result.success(cases.planned(request, actorId()));
    }

    @BusinessPermission("facility.verify")
    @PostMapping("/{id}/verify")
    @BusinessWrite("safety_officer")
    public Result<Detail> verify(@PathVariable long id, @RequestBody VerifyRequest request) {
        return Result.success(cases.verify(id, request, actorId()));
    }

    @BusinessPermission("facility.plan")
    @PostMapping("/{id}/plan")
    @BusinessWrite("safety_officer")
    public Result<Detail> plan(@PathVariable long id, @RequestBody PlanRequest request) {
        return Result.success(cases.plan(id, request, actorId()));
    }

    @BusinessPermission("facility.approve")
    @PostMapping("/{id}/approve")
    @BusinessWrite("safety_officer")
    public Result<Detail> approve(@PathVariable long id, @RequestBody DecisionRequest request) {
        return Result.success(cases.approve(id, request, actorId()));
    }

    @BusinessPermission("facility.execute")
    @PostMapping("/{id}/execute")
    @BusinessWrite("safety_officer")
    public Result<Detail> execute(@PathVariable long id, @RequestBody ExecutionRequest request) {
        return Result.success(cases.execute(id, request, actorId()));
    }

    @BusinessPermission("facility.execute")
    @PostMapping("/{id}/cancel")
    @BusinessWrite("safety_officer")
    public Result<Detail> cancel(@PathVariable long id, @RequestBody NoteRequest request) {
        return Result.success(cases.cancel(id, request, actorId()));
    }

    @BusinessPermission("facility.work")
    @PostMapping("/{id}/work")
    @BusinessWrite({"safety_officer", "inspector"})
    public Result<Detail> work(@PathVariable long id, @RequestBody WorkRequest request) {
        return Result.success(cases.work(id, request, actorId()));
    }

    @BusinessPermission("facility.restore")
    @PostMapping("/{id}/restore")
    @BusinessWrite("safety_officer")
    public Result<Detail> restore(@PathVariable long id, @RequestBody RestoreRequest request) {
        return Result.success(cases.restore(id, request, actorId()));
    }

    @BusinessPermission("facility.close")
    @PostMapping("/{id}/close")
    @BusinessWrite("safety_officer")
    public Result<Detail> close(@PathVariable long id, @RequestBody NoteRequest request) {
        return Result.success(cases.close(id, request, actorId()));
    }

    private long actorId() {
        Long id = BusinessActor.currentId();
        if (id == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "请使用已绑定的业务身份");
        }
        return id;
    }
}

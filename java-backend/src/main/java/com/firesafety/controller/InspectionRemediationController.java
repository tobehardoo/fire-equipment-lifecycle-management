package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessMemberRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.dto.InspectionRemediation;
import com.firesafety.service.InspectionRemediationService;
import com.firesafety.service.SpatialScopeResolver;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/remediations")
public class InspectionRemediationController {
    private final InspectionRemediationService service;
    private final SpatialScopeResolver spatialScope;

    public InspectionRemediationController(InspectionRemediationService service, SpatialScopeResolver spatialScope) {
        this.service = service;
        this.spatialScope = spatialScope;
    }

    @BusinessPermission("remediation.view")
    @GetMapping("/page")
    @BusinessMemberRead
    public Result<PageResult<InspectionRemediation.Summary>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) Boolean open,
            @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) Long itemId,
            @RequestParam(required = false) Long inspectionId,
            @RequestParam(required = false) List<InspectionRemediation.Status> status,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(service.page(current, size, open, overdue, itemId, inspectionId, status, scoped));
    }

    @BusinessPermission("remediation.view")
    @GetMapping("/{id}")
    @BusinessMemberRead
    public Result<InspectionRemediation.Detail> detail(@PathVariable long id) {
        return Result.success(service.detail(id));
    }

    @BusinessPermission("remediation.assign")
    @GetMapping("/{id}/assignees")
    @BusinessMemberRead
    public Result<List<InspectionRemediation.Assignee>> assignees(@PathVariable long id) {
        return Result.success(service.assignees(id));
    }

    @BusinessPermission("remediation.view")
    @GetMapping("/{id}/evidence/{evidenceId}")
    @BusinessMemberRead
    public ResponseEntity<byte[]> evidence(@PathVariable long id, @PathVariable long evidenceId) {
        var evidence = service.evidence(id, evidenceId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(evidence.contentType()))
                .header("X-Content-Type-Options", "nosniff")
                .body(evidence.content());
    }

    @BusinessPermission("remediation.assign")
    @PostMapping("/{id}/assign")
    @BusinessWrite("safety_officer")
    public Result<InspectionRemediation.Summary> assign(@PathVariable long id,
                                                       @RequestBody InspectionRemediation.Assignment request) {
        return Result.success(service.assign(id, request, BusinessActor.currentId()));
    }

    @BusinessPermission("remediation.work")
    @PostMapping("/{id}/work")
    @BusinessWrite({"safety_officer", "inspector"})
    public Result<InspectionRemediation.Summary> submitWork(@PathVariable long id,
                                                           @RequestBody InspectionRemediation.Work request) {
        return Result.success(service.submitWork(id, request, BusinessActor.currentId()));
    }

    @BusinessPermission("remediation.review")
    @PostMapping("/{id}/review")
    @BusinessWrite("safety_officer")
    public Result<InspectionRemediation.Summary> review(@PathVariable long id,
                                                       @RequestBody InspectionRemediation.Review request) {
        return Result.success(service.review(id, request, BusinessActor.currentId()));
    }

    @BusinessPermission("remediation.review")
    @PostMapping("/{id}/refer-scrap")
    @BusinessWrite("safety_officer")
    public Result<InspectionRemediation.Summary> referToScrap(@PathVariable long id,
                                                             @RequestBody InspectionRemediation.Work request) {
        return Result.success(service.referToScrap(id, request, BusinessActor.currentId()));
    }
}

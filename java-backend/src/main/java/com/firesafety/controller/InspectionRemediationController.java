package com.firesafety.controller;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessMemberRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRemediation;
import com.firesafety.service.InspectionRemediationService;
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

    public InspectionRemediationController(InspectionRemediationService service) {
        this.service = service;
    }

    @GetMapping("/page")
    @BusinessMemberRead
    public Result<PageResult<InspectionRemediation.Summary>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) Boolean open,
            @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) Long itemId) {
        return Result.success(service.page(current, size, open, overdue, itemId));
    }

    @GetMapping("/{id}")
    @BusinessMemberRead
    public Result<InspectionRemediation.Detail> detail(@PathVariable long id) {
        return Result.success(service.detail(id));
    }

    @GetMapping("/{id}/assignees")
    @BusinessMemberRead
    public Result<List<InspectionRemediation.Assignee>> assignees(@PathVariable long id) {
        var actor = BusinessActor.current();
        if (actor == null || actor.id() == null
                || !List.of("admin", "safety_officer").contains(actor.role())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有管理员和安全员可以选择整改责任人");
        }
        return Result.success(service.assignees(id));
    }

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

    @PostMapping("/{id}/assign")
    @BusinessWrite("safety_officer")
    public Result<InspectionRemediation.Summary> assign(@PathVariable long id,
                                                       @RequestBody InspectionRemediation.Assignment request) {
        return Result.success(service.assign(id, request, BusinessActor.currentId()));
    }

    @PostMapping("/{id}/work")
    @BusinessWrite({"safety_officer", "inspector"})
    public Result<InspectionRemediation.Summary> submitWork(@PathVariable long id,
                                                           @RequestBody InspectionRemediation.Work request) {
        return Result.success(service.submitWork(id, request, BusinessActor.currentId()));
    }

    @PostMapping("/{id}/review")
    @BusinessWrite("safety_officer")
    public Result<InspectionRemediation.Summary> review(@PathVariable long id,
                                                       @RequestBody InspectionRemediation.Review request) {
        return Result.success(service.review(id, request, BusinessActor.currentId()));
    }

    @PostMapping("/{id}/refer-scrap")
    @BusinessWrite("safety_officer")
    public Result<InspectionRemediation.Summary> referToScrap(@PathVariable long id,
                                                             @RequestBody InspectionRemediation.Work request) {
        return Result.success(service.referToScrap(id, request, BusinessActor.currentId()));
    }
}

package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessAdminRead;
import com.firesafety.auth.BusinessScopeDirectory;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.service.AuditHistoryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/business-administration")
public class BusinessAdministrationController {
    private final BusinessScopeDirectory directory;
    private final AuditHistoryService audit;

    public BusinessAdministrationController(BusinessScopeDirectory directory, AuditHistoryService audit) {
        this.directory = directory;
        this.audit = audit;
    }

    @BusinessPermission("system.manage")
    @GetMapping("/scopes")
    @BusinessAdminRead
    public Result<BusinessScopeDirectory.Directory> scopes() {
        return Result.success(directory.directory());
    }

    @BusinessPermission("system.manage")
    @PutMapping("/scopes/{userId}")
    @BusinessWrite
    public Result<Void> replaceScope(@PathVariable long userId, @Valid @RequestBody ScopeChange change) {
        directory.replace(userId, change.restricted(), change.buildings());
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @GetMapping("/audit")
    @BusinessAdminRead
    public Result<PageResult<AuditHistoryService.Entry>> history(
            @RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) Long userId, @RequestParam(required = false) String action,
            @RequestParam(required = false) String equipmentNo, @RequestParam(required = false) String result) {
        return Result.success(audit.page(current, size, userId, action, equipmentNo, result));
    }

    public record ScopeChange(@NotNull Boolean restricted, List<String> buildings) {
    }
}

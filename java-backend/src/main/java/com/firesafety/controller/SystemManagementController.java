package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.auth.BusinessSelfRead;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.service.SystemManagementService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/system-management")
public class SystemManagementController {
    private final SystemManagementService management;

    public SystemManagementController(SystemManagementService management) {
        this.management = management;
    }

    @BusinessPermission("system.manage")
    @GetMapping("/overview")
    public Result<SystemManagementService.Overview> overview() {
        return Result.success(management.overview());
    }

    @BusinessPermission("system.manage")
    @GetMapping("/users/{id}/sources")
    public Result<List<SystemManagementService.GrantSource>> sources(@PathVariable long id) {
        return Result.success(management.grantSources(id));
    }

    @BusinessPermission("system.manage")
    @GetMapping("/management-audit")
    public Result<PageResult<SystemManagementService.ManagementAudit>> audit(
            @RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) Long actorId, @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType, @RequestParam(required = false) String targetKey) {
        return Result.success(management.auditHistory(current, size, actorId, action, targetType, targetKey));
    }

    @BusinessSelfRead
    @GetMapping("/dictionaries/{key}/enabled")
    public Result<List<SystemManagementService.DictionaryItem>> enabledDictionary(@PathVariable String key) {
        return Result.success(management.enabledDictionary(key));
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PostMapping("/roles")
    public Result<Void> createRole(@RequestBody SystemManagementService.RoleDraft draft) {
        management.createRole(draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/roles/{key}")
    public Result<Void> updateRole(@PathVariable String key, @RequestBody SystemManagementService.RoleEdit draft) {
        management.updateRole(key, draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PostMapping("/departments")
    public Result<Long> createDepartment(@RequestBody SystemManagementService.DepartmentDraft draft) {
        return Result.success(management.createDepartment(draft));
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/departments/{id}")
    public Result<Void> updateDepartment(@PathVariable long id,
                                         @RequestBody SystemManagementService.DepartmentDraft draft) {
        management.updateDepartment(id, draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PostMapping("/users")
    public Result<Long> createUser(@RequestBody SystemManagementService.UserDraft draft) {
        return Result.success(management.createUser(draft));
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/users/{id}")
    public Result<Void> updateUser(@PathVariable long id, @RequestBody SystemManagementService.UserEdit draft) {
        management.updateUser(id, draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/users/{id}/assignments")
    public Result<Void> replaceAssignments(@PathVariable long id,
                                            @RequestBody List<SystemManagementService.AssignmentDraft> assignments) {
        management.replaceAssignments(id, assignments);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/menus/{key}")
    public Result<Void> updateMenu(@PathVariable String key, @RequestBody SystemManagementService.MenuDraft draft) {
        management.updateMenu(key, draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PostMapping("/dictionary-types")
    public Result<Void> createDictionaryType(@RequestBody SystemManagementService.DictionaryTypeDraft draft) {
        management.createDictionaryType(draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/dictionary-types/{key}")
    public Result<Void> updateDictionaryType(@PathVariable String key,
                                             @RequestBody SystemManagementService.DictionaryTypeEdit draft) {
        management.updateDictionaryType(key, draft);
        return Result.success();
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PostMapping("/dictionary-items")
    public Result<Long> createDictionaryItem(@RequestBody SystemManagementService.DictionaryItemDraft draft) {
        return Result.success(management.createDictionaryItem(draft));
    }

    @BusinessPermission("system.manage")
    @BusinessWrite
    @PutMapping("/dictionary-items/{id}")
    public Result<Void> updateDictionaryItem(@PathVariable long id,
                                             @RequestBody SystemManagementService.DictionaryItemEdit draft) {
        management.updateDictionaryItem(id, draft);
        return Result.success();
    }
}

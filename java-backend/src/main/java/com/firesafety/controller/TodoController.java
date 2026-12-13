package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessWrite;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.dto.TodoView;
import com.firesafety.entity.Todo;
import com.firesafety.service.SpatialScopeResolver;
import com.firesafety.service.TodoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 待办管理控制器。
 *
 * <p>待办是系统"主动性"的落点：定时巡检写入待办，前端用角标提示，
 * 不做消息推送（ADR 0004）。
 */
@Tag(name = "待办与巡检")
@RestController
@RequestMapping("/api/todos")
@RequiredArgsConstructor
@Validated
public class TodoController {

    private final TodoService todoService;
    private final SpatialScopeResolver spatialScope;

    @Operation(summary = "分页查询待办")
    @BusinessPermission("todo.view")
    @GetMapping("/page")
    public Result<PageResult<TodoView>> page(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "状态：0 待处理，1 已处理") @RequestParam(required = false) Integer status,
            @Parameter(description = "类型：INSPECTION/MAINTENANCE/SCRAP") @RequestParam(required = false) String todoType,
            @Parameter(description = "优先级：1 最高") @RequestParam(required = false) Integer priority,
            @Parameter(description = "只查询已超期且待处理的待办") @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(todoService.pageTodos(current, size, status, todoType, priority, overdue, scoped));
    }

    @Operation(summary = "待处理待办数量（前端角标）")
    @BusinessPermission("todo.view")
    @GetMapping("/count")
    public Result<Map<String, Object>> count(
            @RequestParam(required = false) String todoType,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(Map.of("pending", todoService.countPending(todoType, scoped)));
    }

    @Operation(summary = "处理待办")
    @BusinessPermission("todo.handle")
    @PostMapping("/{id}/handle")
    @BusinessWrite("inspector")
    public Result<Todo> handle(
            @Parameter(description = "待办ID") @PathVariable Long id) {
        return Result.success(todoService.handle(id, BusinessActor.currentId()));
    }

    @Operation(summary = "立即执行一次到期扫描（演示与手动补扫）")
    @BusinessPermission("masterdata.manage")
    @PostMapping("/scan")
    @BusinessWrite
    public Result<Map<String, Object>> scan() {
        int created = todoService.scanAndGenerate();
        return Result.success(Map.of("created", created, "pending", todoService.countPending()));
    }
}

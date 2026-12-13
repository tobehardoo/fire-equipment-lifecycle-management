package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessWrite;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.entity.InspectionRecord;
import com.firesafety.service.InspectionService;
import com.firesafety.service.SpatialScopeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 巡检管理控制器。
 */
@Tag(name = "巡检管理")
@RestController
@RequestMapping("/api/inspections")
@RequiredArgsConstructor
@Validated
public class InspectionController {

    private final InspectionService inspectionService;
    private final SpatialScopeResolver spatialScope;

    @Operation(summary = "提交巡检记录")
    @BusinessPermission("inspection.submit")
    @PostMapping("/create")
    @BusinessWrite("inspector")
    public Result<InspectionRecord> create(@RequestBody InspectionRequest request) {
        request.setInspectorId(BusinessActor.currentId());
        return Result.success(inspectionService.submit(request));
    }

    @Operation(summary = "分页查询巡检记录")
    @BusinessPermission("inspection.view")
    @GetMapping("/page")
    public Result<PageResult<InspectionRecord>> page(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "器材ID") @RequestParam(required = false) Long itemId,
            @Parameter(description = "结果：1 正常，2 异常") @RequestParam(required = false) Integer result,
            @RequestParam(required = false) Long todoId,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        Page<InspectionRecord> page = new Page<>(current, size);
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(PageResult.from(inspectionService.pageRecords(page, itemId, result, todoId, scoped)));
    }

    @Operation(summary = "获取单条巡检记录")
    @BusinessPermission("inspection.view")
    @GetMapping("/get/{id}")
    public Result<InspectionRecord> getById(@Parameter(description = "记录ID") @PathVariable Long id) {
        InspectionRecord record = inspectionService.getRecord(id);
        if (record == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        return Result.success(record);
    }
}

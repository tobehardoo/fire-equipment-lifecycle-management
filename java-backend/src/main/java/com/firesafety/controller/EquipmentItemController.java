package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.dto.EquipmentDetail;
import com.firesafety.dto.EquipmentItemView;
import com.firesafety.dto.ItemActionRequest;
import com.firesafety.dto.MaintenanceFinishRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.SpatialScopeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 器材个体管理控制器。
 *
 * <p>每个动作对应一个明确的意图端点，而不是一个通用 update 接口。
 * 这样"报废"就不会被误表达成"把状态字段改成 60"，
 * 跃迁规则与履历留痕也就无法被绕过。
 */
@Tag(name = "器材台账")
@RestController
@RequestMapping("/api/equipment-items")
@RequiredArgsConstructor
@Validated
public class EquipmentItemController {

    private final EquipmentItemService itemService;
    private final SpatialScopeResolver spatialScope;

    @Operation(summary = "分页查询器材台账（含型号名、点位名、风险等级）")
    @BusinessPermission("equipment.view")
    @GetMapping("/page")
    public Result<PageResult<EquipmentItemView>> page(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "器材编号或序列号") @RequestParam(required = false) String keyword,
            @Parameter(description = "型号ID") @RequestParam(required = false) Long modelId,
            @Parameter(description = "点位ID") @RequestParam(required = false) Long locationId,
            @Parameter(description = "生命周期阶段") @RequestParam(required = false) Integer status,
            @Parameter(description = "合规风险：ok/soon/over/aged/noloc")
            @RequestParam(required = false) String riskLevel,
            @Parameter(description = "到期窗口天数（7/15/30）") @RequestParam(required = false) Integer dueWindow,
            @Parameter(description = "是否包含在库未绑定点位器材") @RequestParam(required = false) Boolean includeUnassigned,
            @Parameter(description = "片区ID") @RequestParam(required = false) Long regionId,
            @Parameter(description = "楼栋名称") @RequestParam(required = false) String building,
            @Parameter(description = "楼层") @RequestParam(required = false) String floor) {
        var scopedLocations = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(itemService.pageItems(
                current, size, keyword, modelId, locationId, status, riskLevel,
                dueWindow, includeUnassigned, scopedLocations));
    }

    @Operation(summary = "获取器材详情与完整履历")
    @BusinessPermission("equipment.view")
    @GetMapping("/get/{id}")
    public Result<EquipmentDetail> getById(@Parameter(description = "器材ID") @PathVariable Long id) {
        return Result.success(itemService.getDetail(id));
    }

    @Operation(summary = "查询可用台数（按型号与点位聚合）")
    @BusinessPermission("equipment.view")
    @GetMapping("/availability")
    public Result<Map<String, Object>> availability(
            @Parameter(description = "型号ID") @RequestParam Long modelId,
            @Parameter(description = "点位ID，缺省统计全部点位") @RequestParam(required = false) Long locationId) {
        long count = itemService.countAvailable(modelId, locationId);
        return Result.success(Map.of("modelId", modelId, "count", count));
    }

    @Operation(summary = "启用器材（在库 → 在用）")
    @BusinessPermission("equipment.dispose")
    @PostMapping("/{id}/enable")
    @BusinessWrite("safety_officer")
    public Result<EquipmentItem> enable(
            @Parameter(description = "器材ID") @PathVariable Long id,
            @RequestBody ItemActionRequest request) {
        return Result.success(itemService.enable(id, request.getLocationId()));
    }

    @Operation(summary = "调拨器材（变更点位）")
    @BusinessPermission("equipment.dispose")
    @PostMapping("/{id}/transfer")
    @BusinessWrite("safety_officer")
    public Result<EquipmentItem> transfer(
            @Parameter(description = "器材ID") @PathVariable Long id,
            @RequestBody ItemActionRequest request) {
        return Result.success(itemService.transfer(id, request.getLocationId()));
    }

    @Operation(summary = "送维保（在用 → 维保中）")
    @BusinessPermission("equipment.dispose")
    @PostMapping("/{id}/maintenance/start")
    @BusinessWrite("safety_officer")
    public Result<EquipmentItem> startMaintenance(
            @Parameter(description = "器材ID") @PathVariable Long id,
            @RequestBody(required = false) ItemActionRequest request) {
        return Result.success(itemService.startMaintenance(id,
                request == null ? null : request.getReason()));
    }

    @Operation(summary = "维保完成（维保中 → 在用），可同时登记维保明细")
    @BusinessPermission("equipment.dispose")
    @PostMapping("/{id}/maintenance/finish")
    @BusinessWrite("safety_officer")
    public Result<EquipmentItem> finishMaintenance(
            @Parameter(description = "器材ID") @PathVariable Long id,
            @RequestBody(required = false) MaintenanceFinishRequest request) {
        if (request != null) {
            request.setOperatorId(BusinessActor.currentId());
        }
        return Result.success(itemService.finishMaintenance(id, request));
    }

    @Operation(summary = "标记待报废")
    @BusinessPermission("equipment.scrap")
    @PostMapping("/{id}/pending-scrap")
    @BusinessWrite("safety_officer")
    public Result<EquipmentItem> markPendingScrap(
            @Parameter(description = "器材ID") @PathVariable Long id,
            @RequestBody(required = false) ItemActionRequest request) {
        return Result.success(itemService.markPendingScrap(id,
                request == null ? null : request.getReason()));
    }

    @Operation(summary = "报废器材（不可逆）")
    @BusinessPermission("equipment.scrap")
    @PostMapping("/{id}/scrap")
    @BusinessWrite("safety_officer")
    public Result<EquipmentItem> scrap(
            @Parameter(description = "器材ID") @PathVariable Long id,
            @RequestBody(required = false) ItemActionRequest request) {
        return Result.success(itemService.scrap(id,
                request == null ? null : request.getReason()));
    }
}

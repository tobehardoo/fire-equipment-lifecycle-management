package com.firesafety.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.dto.OrderLine;
import com.firesafety.dto.PurchaseRequestCreateRequest;
import com.firesafety.entity.PurchaseOrder;
import com.firesafety.entity.PurchaseRequest;
import com.firesafety.service.PurchaseFlowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 采购链路控制器：申请 → 批准 → 转单 → 收货实体化。
 */
@Tag(name = "采购链路")
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Validated
public class PurchaseController {

    private final PurchaseFlowService purchaseFlowService;

    // ============================================================
    // 采购申请
    // ============================================================

    @Operation(summary = "创建采购申请")
    @PostMapping("/purchase-requests/create")
    public Result<PurchaseRequest> createRequest(@RequestBody PurchaseRequestCreateRequest request) {
        return Result.success(purchaseFlowService.createRequest(request));
    }

    @Operation(summary = "分页查询采购申请")
    @GetMapping("/purchase-requests/page")
    public Result<PageResult<PurchaseRequest>> pageRequests(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "状态：10 待审批，20 已批准，30 已驳回，40 已转单")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "型号ID") @RequestParam(required = false) Long modelId) {
        Page<PurchaseRequest> page = new Page<>(current, size);
        return Result.success(PageResult.from(purchaseFlowService.pageRequests(page, status, modelId)));
    }

    @Operation(summary = "批准采购申请")
    @PostMapping("/purchase-requests/{id}/approve")
    public Result<PurchaseRequest> approve(
            @Parameter(description = "申请ID") @PathVariable Long id,
            @Parameter(description = "审批人ID") @RequestParam(required = false) Long approverId) {
        return Result.success(purchaseFlowService.approve(id, approverId));
    }

    @Operation(summary = "驳回采购申请")
    @PostMapping("/purchase-requests/{id}/reject")
    public Result<PurchaseRequest> reject(
            @Parameter(description = "申请ID") @PathVariable Long id,
            @Parameter(description = "审批人ID") @RequestParam(required = false) Long approverId,
            @Parameter(description = "驳回原因") @RequestParam(required = false) String reason) {
        return Result.success(purchaseFlowService.reject(id, approverId, reason));
    }

    @Operation(summary = "已批准的申请转采购单（幂等）")
    @PostMapping("/purchase-requests/{id}/convert")
    public Result<PurchaseOrder> convert(
            @Parameter(description = "申请ID") @PathVariable Long id,
            @Parameter(description = "供应商ID") @RequestParam Long supplierId,
            @Parameter(description = "创建人ID") @RequestParam(required = false) Long createdBy) {
        return Result.success(purchaseFlowService.convertToOrder(id, supplierId, createdBy));
    }

    // ============================================================
    // 采购单与收货
    // ============================================================

    @Operation(summary = "分页查询采购单")
    @GetMapping("/purchase-orders/page")
    public Result<PageResult<PurchaseOrder>> pageOrders(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "状态：30 采购中，40 已入库") @RequestParam(required = false) Integer status) {
        Page<PurchaseOrder> page = new Page<>(current, size);
        return Result.success(PageResult.from(purchaseFlowService.pageOrders(page, status)));
    }

    @Operation(summary = "查询采购单明细行")
    @GetMapping("/purchase-orders/{id}/lines")
    public Result<List<OrderLine>> lines(@Parameter(description = "采购单ID") @PathVariable Long id) {
        return Result.success(purchaseFlowService.lines(id));
    }

    @Operation(summary = "收货：逐台生成器材编号并入库")
    @PostMapping("/purchase-orders/{id}/receive")
    public Result<Map<String, Object>> receive(@Parameter(description = "采购单ID") @PathVariable Long id) {
        return Result.success(purchaseFlowService.receive(id));
    }
}

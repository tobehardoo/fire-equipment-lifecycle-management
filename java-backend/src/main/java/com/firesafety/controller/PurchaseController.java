package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessWrite;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.dto.OrderLine;
import com.firesafety.dto.PurchaseReceiptView;
import com.firesafety.dto.PurchaseReceiveRequest;
import com.firesafety.dto.PurchaseRequestCreateRequest;
import com.firesafety.dto.PurchaseRequestView;
import com.firesafety.entity.PurchaseOrder;
import com.firesafety.entity.PurchaseRequest;
import com.firesafety.service.PurchaseFlowService;
import com.firesafety.service.SpatialScopeResolver;
import jakarta.servlet.http.HttpServletRequest;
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
@Validated
public class PurchaseController {

    private final PurchaseFlowService purchaseFlowService;
    private final SpatialScopeResolver spatialScope;

    public PurchaseController(PurchaseFlowService purchaseFlowService) {
        this(purchaseFlowService, SpatialScopeResolver.NO_OP);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PurchaseController(PurchaseFlowService purchaseFlowService, SpatialScopeResolver spatialScope) {
        this.purchaseFlowService = purchaseFlowService;
        this.spatialScope = spatialScope;
    }

    // ============================================================
    // 采购申请
    // ============================================================

    @Operation(summary = "创建采购申请")
    @BusinessPermission("request.create")
    @PostMapping("/purchase-requests/create")
    @BusinessWrite({"safety_officer", "inspector", "purchaser"})
    public Result<PurchaseRequest> createRequest(
            @RequestBody PurchaseRequestCreateRequest request,
            HttpServletRequest httpRequest) {
        request.setApplicantId(BusinessActor.currentId());
        boolean isAgent = httpRequest != null
                && org.springframework.util.StringUtils.hasText(httpRequest.getHeader("X-Firesafety-Agent-Tool"));
        // 始终由服务端覆盖来源字段，防止请求体伪造或空白 Header 绕过权限审计。
        request.setSource(isAgent ? "AGENT" : "MANUAL");
        return Result.success(purchaseFlowService.createRequest(request));
    }

    @Operation(summary = "修改待审批或已驳回的采购申请")
    @BusinessPermission("request.create")
    @PutMapping("/purchase-requests/{id}")
    @BusinessWrite({"safety_officer", "inspector", "purchaser"})
    public Result<PurchaseRequest> updateRequest(
            @PathVariable Long id,
            @RequestBody PurchaseRequestCreateRequest request) {
        return Result.success(purchaseFlowService.updateRequest(id, request));
    }

    @Operation(summary = "撤回已批准的采购申请")
    @BusinessPermission("request.approve")
    @PostMapping("/purchase-requests/{id}/withdraw")
    @BusinessWrite("safety_officer")
    public Result<PurchaseRequest> withdrawApproval(@PathVariable Long id) {
        return Result.success(purchaseFlowService.withdrawApproval(id));
    }

    @Operation(summary = "作废删除未转单的采购申请")
    @BusinessPermission("request.create")
    @DeleteMapping("/purchase-requests/{id}")
    @BusinessWrite({"safety_officer", "inspector", "purchaser"})
    public Result<Void> deleteRequest(@PathVariable Long id) {
        purchaseFlowService.deleteRequest(id);
        return Result.success();
    }

    @Operation(summary = "分页查询采购申请")
    @BusinessPermission("request.view")
    @GetMapping("/purchase-requests/page")
    public Result<PageResult<PurchaseRequestView>> pageRequests(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "状态：10 待审批，20 已批准，30 已驳回，40 已转单")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "型号ID") @RequestParam(required = false) Long modelId,
            @RequestParam(required = false) Long requestId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(purchaseFlowService.pageRequests(
                current, size, status, modelId, requestId, keyword, scoped));
    }

    @Operation(summary = "批准采购申请")
    @BusinessPermission("request.approve")
    @PostMapping("/purchase-requests/{id}/approve")
    @BusinessWrite("safety_officer")
    public Result<PurchaseRequest> approve(
            @Parameter(description = "申请ID") @PathVariable Long id) {
        return Result.success(purchaseFlowService.approve(id, BusinessActor.currentId()));
    }

    @Operation(summary = "驳回采购申请")
    @BusinessPermission("request.approve")
    @PostMapping("/purchase-requests/{id}/reject")
    @BusinessWrite("safety_officer")
    public Result<PurchaseRequest> reject(
            @Parameter(description = "申请ID") @PathVariable Long id,
            @Parameter(description = "驳回原因") @RequestParam(required = false) String reason) {
        return Result.success(purchaseFlowService.reject(id, BusinessActor.currentId(), reason));
    }

    @Operation(summary = "已批准的申请转采购单（幂等）")
    @BusinessPermission("request.convert")
    @PostMapping("/purchase-requests/{id}/convert")
    @BusinessWrite("purchaser")
    public Result<PurchaseOrder> convert(
            @Parameter(description = "申请ID") @PathVariable Long id,
            @Parameter(description = "供应商ID") @RequestParam Long supplierId) {
        return Result.success(purchaseFlowService.convertToOrder(id, supplierId, BusinessActor.currentId()));
    }

    // ============================================================
    // 采购单与收货
    // ============================================================

    @Operation(summary = "分页查询采购单")
    @BusinessPermission("order.view")
    @GetMapping("/purchase-orders/page")
    public Result<PageResult<PurchaseOrder>> pageOrders(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "状态：30 采购中，40 已入库") @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Long requestId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        Page<PurchaseOrder> page = new Page<>(current, size);
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(PageResult.from(purchaseFlowService.pageOrders(page, status, requestId, scoped, keyword)));
    }

    @Operation(summary = "查询采购单明细行")
    @BusinessPermission("order.view")
    @GetMapping("/purchase-orders/{id}/lines")
    public Result<List<OrderLine>> lines(@Parameter(description = "采购单ID") @PathVariable Long id) {
        return Result.success(purchaseFlowService.lines(id));
    }

    @Operation(summary = "分页查询收货记录")
    @BusinessPermission("order.view")
    @GetMapping("/purchase-orders/{id}/receipts")
    public Result<PageResult<PurchaseReceiptView>> receipts(
            @PathVariable Long id, @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size) {
        return Result.success(purchaseFlowService.pageReceipts(id, current, size));
    }

    @Operation(summary = "登记到货批次并将合格器材逐台入库")
    @BusinessPermission("order.receive")
    @PostMapping("/purchase-orders/{id}/receive")
    @BusinessWrite("purchaser")
    public Result<Map<String, Object>> receive(
            @Parameter(description = "采购单ID") @PathVariable Long id,
            @RequestBody(required = false) PurchaseReceiveRequest request) {
        return Result.success(purchaseFlowService.receive(id, request));
    }

    @Operation(summary = "0入库状态下修改采购单供应商")
    @BusinessPermission("request.convert")
    @PutMapping("/purchase-orders/{id}/supplier")
    @BusinessWrite("purchaser")
    public Result<PurchaseOrder> updateOrderSupplier(
            @PathVariable Long id,
            @RequestParam Long supplierId) {
        return Result.success(purchaseFlowService.updateOrderSupplier(id, supplierId));
    }

    @Operation(summary = "0入库状态下取消采购单")
    @BusinessPermission("request.convert")
    @PostMapping("/purchase-orders/{id}/cancel")
    @BusinessWrite("purchaser")
    public Result<PurchaseOrder> cancelOrder(@PathVariable Long id) {
        return Result.success(purchaseFlowService.cancelOrder(id));
    }
}

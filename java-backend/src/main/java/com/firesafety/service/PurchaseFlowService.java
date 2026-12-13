package com.firesafety.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.dto.OrderLine;
import com.firesafety.dto.PurchaseReceiptView;
import com.firesafety.dto.PurchaseReceiveRequest;
import com.firesafety.dto.PurchaseRequestCreateRequest;
import com.firesafety.dto.PurchaseRequestView;
import com.firesafety.entity.PurchaseOrder;
import com.firesafety.entity.PurchaseRequest;

import java.util.List;
import java.util.Map;

/**
 * 采购履约链路服务。
 *
 * <p>链路是单向的：申请 → 批准 → 转单 → 收货实体化。
 * 每一步都只允许从确定的前置状态进入，不能跳步，也不能回退——
 * 否则"这批器材是哪笔钱买的"就无法追溯。
 */
public interface PurchaseFlowService {

    /**
     * 分页查询采购申请。
     */
    PageResult<PurchaseRequestView> pageRequests(long current, long size, Integer status, Long modelId, Long requestId);

    default PageResult<PurchaseRequestView> pageRequests(long current, long size, Integer status, Long modelId,
                                                       Long requestId, String keyword, List<Long> scopedLocationIds) {
        return pageRequests(current, size, status, modelId, requestId);
    }

    /**
     * 创建采购申请。
     */
    PurchaseRequest createRequest(PurchaseRequestCreateRequest request);

    /**
     * 修改待审批或已驳回的采购申请；已驳回修改后自动重置为待审批。
     */
    PurchaseRequest updateRequest(Long id, PurchaseRequestCreateRequest request);

    /**
     * 撤回已批准（未转单）的采购申请，退回待审批。
     */
    PurchaseRequest withdrawApproval(Long id);

    /**
     * 作废/删除未转单的采购申请（逻辑删除）。
     */
    void deleteRequest(Long id);

    /**
     * 批准申请。
     */
    PurchaseRequest approve(Long id, Long approverId);

    /**
     * 驳回申请。
     */
    PurchaseRequest reject(Long id, Long approverId, String reason);

    /**
     * 已批准的申请转采购单。
     *
     * <p>幂等：同一申请重复转单会返回首次生成的采购单，不会重复下单。
     */
    PurchaseOrder convertToOrder(Long requestId, Long supplierId, Long createdBy);

    /**
     * 分页查询采购单。
     */
    Page<PurchaseOrder> pageOrders(Page<PurchaseOrder> page, Integer status, Long requestId);

    default Page<PurchaseOrder> pageOrders(Page<PurchaseOrder> page, Integer status, Long requestId,
                                           List<Long> scopedLocationIds) {
        return pageOrders(page, status, requestId, scopedLocationIds, null);
    }

    default Page<PurchaseOrder> pageOrders(Page<PurchaseOrder> page, Integer status, Long requestId,
                                           List<Long> scopedLocationIds, String keyword) {
        return pageOrders(page, status, requestId);
    }

    /**
     * 查询采购单行。
     */
    List<OrderLine> lines(Long orderId);

    PageResult<PurchaseReceiptView> pageReceipts(Long orderId, long current, long size);

    /**
     * 收货：为每一台器材生成编号并入库。
     *
     * <p>这是把"金额"变成"资产"的一步：一条采购行会展开成 N 台可追溯的器材，
     * 每台都有自己的编号、报废期限与履历。
     *
     * @return 收货结果：生成台数、器材编号、订单号、订单状态
     */
    Map<String, Object> receive(Long orderId, PurchaseReceiveRequest request);

    /**
     * 0 入库状态下修改采购单供应商。
     */
    PurchaseOrder updateOrderSupplier(Long orderId, Long supplierId);

    /**
     * 0 入库状态下取消采购单，并将原申请退回已批准状态。
     */
    PurchaseOrder cancelOrder(Long orderId);
}

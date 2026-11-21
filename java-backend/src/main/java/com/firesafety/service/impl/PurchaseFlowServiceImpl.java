package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.PurchaseOrderStatusEnum;
import com.firesafety.common.enums.PurchaseRequestStatusEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.OrderLine;
import com.firesafety.dto.PurchaseReceiveRequest;
import com.firesafety.dto.PurchaseRequestCreateRequest;
import com.firesafety.dto.PurchaseRequestView;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.entity.PurchaseOrder;
import com.firesafety.entity.PurchaseRequest;
import com.firesafety.entity.Supplier;
import com.firesafety.mapper.PurchaseFlowMapper;
import com.firesafety.mapper.PurchaseOrderMapper;
import com.firesafety.mapper.PurchaseRequestMapper;
import com.firesafety.mapper.SupplierMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.PurchaseFlowService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 采购履约链路实现。
 */
@Service
public class PurchaseFlowServiceImpl implements PurchaseFlowService {

    private final PurchaseRequestMapper requestMapper;
    private final PurchaseOrderMapper orderMapper;
    private final PurchaseFlowMapper flowMapper;
    private final SupplierMapper supplierMapper;
    private final EquipmentModelService modelService;
    private final EquipmentItemService itemService;
    private final LifecycleEventService eventService;

    public PurchaseFlowServiceImpl(PurchaseRequestMapper requestMapper,
                                   PurchaseOrderMapper orderMapper,
                                   PurchaseFlowMapper flowMapper,
                                   SupplierMapper supplierMapper,
                                   EquipmentModelService modelService,
                                   EquipmentItemService itemService,
                                   LifecycleEventService eventService) {
        this.requestMapper = requestMapper;
        this.orderMapper = orderMapper;
        this.flowMapper = flowMapper;
        this.supplierMapper = supplierMapper;
        this.modelService = modelService;
        this.itemService = itemService;
        this.eventService = eventService;
    }

    @Override
    public PageResult<PurchaseRequestView> pageRequests(long current, long size, Integer status, Long modelId) {
        long pageSize = size > 0 ? size : 10;
        long pageNo = current > 0 ? current : 1;
        Page<PurchaseRequestView> page = new Page<>(pageNo, pageSize);
        // 审批界面要的是"谁提的、什么型号、装到哪"，一次 JOIN 取齐，避免前端再拼一遍
        return PageResult.from(requestMapper.selectViewPage(page, status, modelId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseRequest createRequest(PurchaseRequestCreateRequest request) {
        if (request.getModelId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "型号ID不能为空");
        }
        if (request.getQuantity() == null || request.getQuantity() <= 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "申请数量必须大于 0");
        }
        EquipmentModel model = modelService.getById(request.getModelId());
        if (model == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "型号不存在");
        }

        PurchaseRequest entity = new PurchaseRequest();
        entity.setRequestNo(String.format("PR-%d-%04d",
                LocalDate.now().getYear(), flowMapper.nextRequestSeq()));
        entity.setModelId(request.getModelId());
        entity.setQuantity(request.getQuantity());
        entity.setReason(request.getReason() == null ? 1 : request.getReason());
        entity.setTargetLocationId(request.getTargetLocationId());
        entity.setStatus(PurchaseRequestStatusEnum.PENDING.getCode());
        entity.setApplicantId(request.getApplicantId());
        entity.setSource("MANUAL");
        entity.setRemark(request.getRemark());
        requestMapper.insert(entity);
        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseRequest approve(Long id, Long approverId) {
        if (approverId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "审批人不能为空");
        }
        PurchaseRequest request = requireRequest(id);
        requireRequestStatus(request, PurchaseRequestStatusEnum.APPROVED);

        // 条件更新而非"读对象→改→updateById"：并发时只有一个审批结论能落地
        int updated = requestMapper.decideIfPending(
                id,
                PurchaseRequestStatusEnum.PENDING.getCode(),
                PurchaseRequestStatusEnum.APPROVED.getCode(),
                approverId,
                null);
        if (updated != 1) {
            throw new BusinessException("该申请已被其他审批人处理，请刷新后重试");
        }
        request.setStatus(PurchaseRequestStatusEnum.APPROVED.getCode());
        request.setApproverId(approverId);
        request.setApprovedAt(LocalDateTime.now());
        return request;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseRequest reject(Long id, Long approverId, String reason) {
        if (approverId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "审批人不能为空");
        }
        PurchaseRequest request = requireRequest(id);
        requireRequestStatus(request, PurchaseRequestStatusEnum.REJECTED);

        int updated = requestMapper.decideIfPending(
                id,
                PurchaseRequestStatusEnum.PENDING.getCode(),
                PurchaseRequestStatusEnum.REJECTED.getCode(),
                approverId,
                reason);
        if (updated != 1) {
            throw new BusinessException("该申请已被其他审批人处理，请刷新后重试");
        }
        request.setStatus(PurchaseRequestStatusEnum.REJECTED.getCode());
        request.setApproverId(approverId);
        request.setApprovedAt(LocalDateTime.now());
        request.setRejectReason(reason);
        return request;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseOrder convertToOrder(Long requestId, Long supplierId, Long createdBy) {
        PurchaseRequest request = requireRequest(requestId);

        // 幂等优先于状态校验：已转单的申请再次调用应返回原采购单，
        // 而不是因为状态已变成「已转采购单」而报错。
        String idempotencyKey = "REQ-" + request.getRequestNo();
        LambdaQueryWrapper<PurchaseOrder> existing = new LambdaQueryWrapper<>();
        existing.eq(PurchaseOrder::getIdempotencyKey, idempotencyKey);
        PurchaseOrder duplicated = orderMapper.selectOne(existing);
        if (duplicated != null) {
            return duplicated;
        }

        if (request.getStatus() == null
                || !PurchaseRequestStatusEnum.APPROVED.getCode().equals(request.getStatus())) {
            throw new BusinessException("只有「已批准」的申请可以转采购单，当前为「"
                    + statusLabel(request) + "」");
        }
        if (supplierId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "供应商不能为空");
        }
        Supplier supplier = supplierMapper.selectById(supplierId);
        if (supplier == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "供应商不存在");
        }

        EquipmentModel model = modelService.getById(request.getModelId());
        if (model == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "型号不存在");
        }
        BigDecimal unitPrice = model.getPurchasePrice() == null
                ? BigDecimal.ZERO : model.getPurchasePrice();
        BigDecimal total = unitPrice.multiply(BigDecimal.valueOf(request.getQuantity()));

        PurchaseOrder order = new PurchaseOrder();
        order.setOrderNumber(String.format("PO-%d-%04d",
                LocalDate.now().getYear(), flowMapper.nextOrderSeq()));
        order.setRequestId(request.getId());
        order.setSupplierId(supplierId);
        order.setTotalAmount(total);
        order.setStatus(PurchaseOrderStatusEnum.PURCHASING.getCode());
        order.setOrderTime(LocalDateTime.now());
        order.setCreatedBy(createdBy);
        order.setIdempotencyKey(idempotencyKey);
        orderMapper.insert(order);

        flowMapper.insertOrderLine(order.getId(), request.getModelId(),
                request.getQuantity(), unitPrice);

        request.setStatus(PurchaseRequestStatusEnum.CONVERTED.getCode());
        requestMapper.updateById(request);
        return order;
    }

    @Override
    public Page<PurchaseOrder> pageOrders(Page<PurchaseOrder> page, Integer status) {
        LambdaQueryWrapper<PurchaseOrder> wrapper = new LambdaQueryWrapper<>();
        if (status != null) {
            wrapper.eq(PurchaseOrder::getStatus, status);
        }
        wrapper.orderByDesc(PurchaseOrder::getOrderTime);
        return orderMapper.selectPage(page, wrapper);
    }

    @Override
    public List<OrderLine> lines(Long orderId) {
        return flowMapper.selectLines(orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> receive(Long orderId, PurchaseReceiveRequest request) {
        PurchaseOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "采购单不存在");
        }
        if (order.getStatus() != null
                && PurchaseOrderStatusEnum.RECEIVED.getCode().equals(order.getStatus())) {
            throw new BusinessException("该采购单已入库，无需重复收货");
        }
        if (order.getStatus() == null
                || !PurchaseOrderStatusEnum.PURCHASING.getCode().equals(order.getStatus())) {
            throw new BusinessException("只有「采购中」的采购单可以收货，当前为「"
                    + orderStatusLabel(order) + "」");
        }

        List<OrderLine> lines = flowMapper.selectLines(orderId);
        if (lines.isEmpty()) {
            throw new BusinessException("采购单没有明细行，无法收货");
        }

        LocalDate today = LocalDate.now();
        List<ReceivingLine> receivingLines = prepareReceipt(lines, request, today);
        // 原子抢占：UPDATE ... WHERE status=30 只有一方能成功。抢不到就整体失败，
        // 不能继续生成器材，否则并发两次收货会让库存翻倍。
        int claimed = flowMapper.claimForReceive(
                orderId,
                PurchaseOrderStatusEnum.PURCHASING.getCode(),
                PurchaseOrderStatusEnum.RECEIVED.getCode(),
                today);
        if (claimed != 1) {
            throw new BusinessException("该采购单正在被其他请求收货，请稍后查看结果");
        }

        List<String> equipmentNumbers = new ArrayList<>();

        for (ReceivingLine line : receivingLines) {
            for (int i = 0; i < line.quantity(); i++) {
                EquipmentItem item = new EquipmentItem();
                item.setEquipmentNo(String.format("FE-%d-%04d", today.getYear(), flowMapper.nextEquipmentSeq()));
                item.setModelId(line.modelId());
                item.setStatus(EquipmentStatusEnum.PENDING_INBOUND.getCode());
                item.setSupplierId(order.getSupplierId());
                item.setPurchaseOrderId(orderId);
                item.setProducedAt(line.producedAt());
                item.setExpireAt(line.expireAt());
                item.setVersion(0);
                if (!itemService.save(item)) {
                    throw new BusinessException("器材入库保存失败，请重试");
                }

                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("orderNumber", order.getOrderNumber());
                detail.put("modelCode", line.modelCode());
                eventService.record(item.getId(), LifecycleEventTypeEnum.CREATED,
                        null, EquipmentStatusEnum.PENDING_INBOUND, detail);

                // 待入库 → 在库，复用状态机而不是直接赋 status
                itemService.inbound(item.getId());
                equipmentNumbers.add(item.getEquipmentNo());
            }

            if (flowMapper.addInboundQuantity(line.lineId(), line.quantity()) != 1) {
                throw new BusinessException("采购单明细已变更，收货未完成，请刷新后重试");
            }
        }

        // 状态与实到日期已在 claimForReceive 中原子写入，这里只更新内存对象供响应使用。
        order.setStatus(PurchaseOrderStatusEnum.RECEIVED.getCode());
        order.setActualDeliveryDate(today);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderNumber", order.getOrderNumber());
        result.put("generated", equipmentNumbers.size());
        result.put("equipmentNumbers", equipmentNumbers);
        result.put("status", order.getStatus());
        return result;
    }

    private List<ReceivingLine> prepareReceipt(List<OrderLine> lines, PurchaseReceiveRequest request, LocalDate today) {
        if (request == null || request.lines() == null || request.lines().isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写每条待收货明细的生产日期");
        }
        Map<Long, LocalDate> productionDates = new HashMap<>();
        for (PurchaseReceiveRequest.Line entry : request.lines()) {
            if (entry == null || entry.lineId() == null || entry.producedAt() == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "采购单明细ID与生产日期不能为空");
            }
            if (entry.producedAt().isAfter(today)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "生产日期不得晚于收货日：" + entry.lineId());
            }
            if (productionDates.putIfAbsent(entry.lineId(), entry.producedAt()) != null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "采购单明细生产日期重复：" + entry.lineId());
            }
        }

        List<ReceivingLine> prepared = new ArrayList<>();
        for (OrderLine line : lines) {
            int remaining = line.getQuantity() == null ? 0 : line.getQuantity()
                    - (line.getInboundQuantity() == null ? 0 : line.getInboundQuantity());
            if (remaining <= 0) {
                continue;
            }
            LocalDate producedAt = productionDates.remove(line.getId());
            if (producedAt == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "缺少采购单明细的生产日期：" + line.getId());
            }
            EquipmentModel model = modelService.getById(line.getModelId());
            if (model == null) {
                throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "采购行引用的型号不存在：" + line.getModelId());
            }
            LocalDate expireAt = expirationDate(model, producedAt);
            if (expireAt.isBefore(today)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "器材已超过使用年限，无法入库：" + line.getId());
            }
            prepared.add(new ReceivingLine(line.getId(), line.getModelId(), model.getModelCode(), remaining,
                    producedAt, expireAt));
        }
        if (!productionDates.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "生产日期只能对应本单的待收货明细");
        }
        return prepared;
    }

    private LocalDate expirationDate(EquipmentModel model, LocalDate producedAt) {
        Integer serviceLife = model.getServiceLifeYears();
        if (serviceLife == null || serviceLife <= 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请先配置型号的使用年限：" + model.getId());
        }
        try {
            return producedAt.plusYears(serviceLife);
        } catch (DateTimeException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "型号的使用年限超出可用日期范围：" + model.getId());
        }
    }

    private record ReceivingLine(Long lineId, Long modelId, String modelCode, int quantity,
                                 LocalDate producedAt, LocalDate expireAt) {
    }

    // ============================================================
    // 内部方法
    // ============================================================

    private PurchaseRequest requireRequest(Long id) {
        PurchaseRequest request = requestMapper.selectById(id);
        if (request == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "采购申请不存在");
        }
        return request;
    }

    private void requireRequestStatus(PurchaseRequest request, PurchaseRequestStatusEnum target) {
        PurchaseRequestStatusEnum current = PurchaseRequestStatusEnum.getByCode(request.getStatus());
        if (current == null) {
            throw new BusinessException("采购申请状态码非法：" + request.getStatus());
        }
        if (!current.canTransitionTo(target)) {
            throw new BusinessException("不允许从「" + current.getDescription()
                    + "」变更为「" + target.getDescription() + "」");
        }
    }

    private String statusLabel(PurchaseRequest request) {
        PurchaseRequestStatusEnum status = PurchaseRequestStatusEnum.getByCode(request.getStatus());
        return status == null ? String.valueOf(request.getStatus()) : status.getDescription();
    }

    private String orderStatusLabel(PurchaseOrder order) {
        PurchaseOrderStatusEnum status = PurchaseOrderStatusEnum.getByCode(order.getStatus());
        return status == null ? String.valueOf(order.getStatus()) : status.getDescription();
    }
}

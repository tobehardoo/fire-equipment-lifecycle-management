package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.PurchaseOrderStatusEnum;
import com.firesafety.common.enums.PurchaseRequestStatusEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.OrderLine;
import com.firesafety.dto.PurchaseReceiptRow;
import com.firesafety.dto.PurchaseReceiptView;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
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
    private final ObjectMapper json;

    public PurchaseFlowServiceImpl(PurchaseRequestMapper requestMapper,
                                   PurchaseOrderMapper orderMapper,
                                   PurchaseFlowMapper flowMapper,
                                   SupplierMapper supplierMapper,
                                   EquipmentModelService modelService,
                                   EquipmentItemService itemService,
                                   LifecycleEventService eventService,
                                   ObjectMapper json) {
        this.requestMapper = requestMapper;
        this.orderMapper = orderMapper;
        this.flowMapper = flowMapper;
        this.supplierMapper = supplierMapper;
        this.modelService = modelService;
        this.itemService = itemService;
        this.eventService = eventService;
        this.json = json;
    }

    @Override
    public PageResult<PurchaseRequestView> pageRequests(long current, long size, Integer status, Long modelId, Long requestId) {
        return pageRequests(current, size, status, modelId, requestId, null, null);
    }

    @Override
    public PageResult<PurchaseRequestView> pageRequests(long current, long size, Integer status, Long modelId,
                                                      Long requestId, String keyword, List<Long> scopedLocationIds) {
        long pageSize = size > 0 ? size : 10;
        long pageNo = current > 0 ? current : 1;
        Page<PurchaseRequestView> page = new Page<>(pageNo, pageSize);
        // 审批界面要的是"谁提的、什么型号、装到哪"，一次 JOIN 取齐，避免前端再拼一遍
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        var result = org.springframework.util.StringUtils.hasText(keyword)
                ? requestMapper.selectViewPageWithKeyword(page, status, modelId, requestId, keyword.trim(), effective)
                : requestMapper.selectViewPage(page, status, modelId, requestId, effective);
        return PageResult.from(result);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseRequest createRequest(PurchaseRequestCreateRequest request) {
        var scope = BusinessDataScope.current();
        if (scope.restricted() && request.getTargetLocationId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请为采购申请选择授权楼栋内的目标点位");
        }
        scope.requireLocation(request.getTargetLocationId());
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
        entity.setSource("AGENT".equalsIgnoreCase(request.getSource()) ? "AGENT" : "MANUAL");
        entity.setRemark(request.getRemark());
        requestMapper.insert(entity);
        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseRequest updateRequest(Long id, PurchaseRequestCreateRequest patch) {
        PurchaseRequest existing = requireRequest(id);
        Integer status = existing.getStatus();
        if (!PurchaseRequestStatusEnum.PENDING.getCode().equals(status)
                && !PurchaseRequestStatusEnum.REJECTED.getCode().equals(status)) {
            throw new BusinessException("只有「待审批」或「已驳回」的申请允许修改，当前为「" + statusLabel(existing) + "」");
        }
        var scope = BusinessDataScope.current();
        if (scope.restricted() && patch.getTargetLocationId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请为采购申请选择授权楼栋内的目标点位");
        }
        scope.requireLocation(patch.getTargetLocationId());
        if (patch.getModelId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "型号ID不能为空");
        }
        if (patch.getQuantity() == null || patch.getQuantity() <= 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "申请数量必须大于 0");
        }
        if (modelService.getById(patch.getModelId()) == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "型号不存在");
        }
        existing.setModelId(patch.getModelId());
        existing.setQuantity(patch.getQuantity());
        existing.setReason(patch.getReason() == null ? existing.getReason() : patch.getReason());
        existing.setTargetLocationId(patch.getTargetLocationId());
        existing.setRemark(patch.getRemark());
        // 驳回后重新编辑提交，自动回到待审批状态并清除旧审批意见
        if (PurchaseRequestStatusEnum.REJECTED.getCode().equals(status)) {
            existing.setStatus(PurchaseRequestStatusEnum.PENDING.getCode());
            existing.setApproverId(null);
            existing.setApprovedAt(null);
            existing.setRejectReason(null);
        }
        requestMapper.updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseRequest withdrawApproval(Long id) {
        PurchaseRequest existing = requireRequest(id);
        if (!PurchaseRequestStatusEnum.APPROVED.getCode().equals(existing.getStatus())) {
            throw new BusinessException("只有「已批准」且未转单的申请可撤回重审，当前为「" + statusLabel(existing) + "」");
        }
        existing.setStatus(PurchaseRequestStatusEnum.PENDING.getCode());
        existing.setApproverId(null);
        existing.setApprovedAt(null);
        requestMapper.updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRequest(Long id) {
        PurchaseRequest existing = requireRequest(id);
        if (PurchaseRequestStatusEnum.CONVERTED.getCode().equals(existing.getStatus())) {
            throw new BusinessException("该申请已转为采购单，请先取消未入库的采购单后再作废申请");
        }
        requestMapper.deleteById(id);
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
    public Page<PurchaseOrder> pageOrders(Page<PurchaseOrder> page, Integer status, Long requestId) {
        return pageOrders(page, status, requestId, null);
    }

    @Override
    public Page<PurchaseOrder> pageOrders(Page<PurchaseOrder> page, Integer status, Long requestId,
                                          List<Long> scopedLocationIds, String keyword) {
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        String kw = keyword != null && !keyword.isBlank() ? keyword.strip() : null;
        return kw == null
                ? orderMapper.selectPageWithTarget(page, status, requestId, effective)
                : orderMapper.selectPageWithTargetAndKeyword(page, status, requestId, effective, kw);
    }

    @Override
    public List<OrderLine> lines(Long orderId) {
        if (BusinessDataScope.current().restricted()) {
            requireOrder(orderMapper.selectById(orderId));
        }
        return flowMapper.selectLines(orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseOrder updateOrderSupplier(Long orderId, Long supplierId) {
        PurchaseOrder order = requireOrder(orderMapper.selectForReceipt(orderId));
        if (!PurchaseOrderStatusEnum.PURCHASING.getCode().equals(order.getStatus())) {
            throw new BusinessException("只有「采购中」的采购单允许修改供应商");
        }
        requireZeroReceived(orderId);
        if (supplierId == null || supplierMapper.selectById(supplierId) == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "供应商不存在");
        }
        order.setSupplierId(supplierId);
        orderMapper.updateById(order);
        return order;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PurchaseOrder cancelOrder(Long orderId) {
        PurchaseOrder order = requireOrder(orderMapper.selectForReceipt(orderId));
        if (!PurchaseOrderStatusEnum.PURCHASING.getCode().equals(order.getStatus())) {
            throw new BusinessException("只有「采购中」的采购单允许取消");
        }
        requireZeroReceived(orderId);
        order.setStatus(PurchaseOrderStatusEnum.CANCELLED.getCode());
        // 释放原申请幂等键，允许重新转单
        if (order.getIdempotencyKey() != null && !order.getIdempotencyKey().startsWith("CANCELLED-")) {
            order.setIdempotencyKey("CANCELLED-" + order.getId() + "-" + order.getIdempotencyKey());
        }
        orderMapper.updateById(order);
        if (order.getRequestId() != null) {
            PurchaseRequest req = requestMapper.selectById(order.getRequestId());
            if (req != null && PurchaseRequestStatusEnum.CONVERTED.getCode().equals(req.getStatus())) {
                req.setStatus(PurchaseRequestStatusEnum.APPROVED.getCode());
                requestMapper.updateById(req);
            }
        }
        return order;
    }

    private void requireZeroReceived(Long orderId) {
        List<OrderLine> orderLines = flowMapper.selectLines(orderId);
        boolean anyReceived = orderLines.stream()
                .anyMatch(line -> line.getInboundQuantity() != null && line.getInboundQuantity() > 0);
        if (anyReceived) {
            throw new BusinessException("该采购单已有实物入库，禁止修改供应商或取消");
        }
    }

    @Override
    public PageResult<PurchaseReceiptView> pageReceipts(Long orderId, long current, long size) {
        requireOrder(orderMapper.selectById(orderId));
        Page<PurchaseReceiptRow> page = new Page<>(Math.max(1, current), Math.max(1, Math.min(100, size)));
        return PageResult.from(flowMapper.pageReceipts(page, orderId).convert(this::receiptView));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> receive(Long orderId, PurchaseReceiveRequest request) {
        String receiptKey = receiptKey(request);
        String requestHash = receiptKey == null ? null : requestHash(request.batches());
        // 同一采购单的收货事务串行，后续收货按锁定后的数量校验。
        PurchaseOrder order = requireOrder(orderMapper.selectForReceipt(orderId));
        if (receiptKey != null) {
            PurchaseReceiptRow saved = flowMapper.findReceipt(orderId, receiptKey);
            if (saved != null) {
                if (!requestHash.equals(saved.getRequestHash())) {
                    throw new BusinessException(ResultCode.PARAM_ERROR, "此收货请求编号已对应其他收货内容");
                }
                return receiptResult(order, receiptView(saved));
            }
        }
        if (PurchaseOrderStatusEnum.RECEIVED.getCode().equals(order.getStatus())) {
            throw new BusinessException("该采购单已入库，无需重复收货");
        }
        int purchasing = PurchaseOrderStatusEnum.PURCHASING.getCode();
        if (!PurchaseOrderStatusEnum.PURCHASING.getCode().equals(order.getStatus())) {
            throw new BusinessException("只有「采购中」的采购单可以收货，当前为「"
                    + orderStatusLabel(order) + "」");
        }

        List<OrderLine> lines = flowMapper.selectLines(orderId);
        if (lines.isEmpty()) {
            throw new BusinessException("采购单没有明细行，无法收货");
        }

        LocalDateTime receivedAt = LocalDateTime.now();
        LocalDate today = receivedAt.toLocalDate();
        List<PurchaseReceiveRequest.Batch> batches = receiptKey == null
                ? legacyBatches(lines, request, today) : request.batches();
        ReceiptPlan plan = prepareReceipt(lines, batches, today);
        int status = purchasing;
        if (plan.complete()) {
            status = PurchaseOrderStatusEnum.RECEIVED.getCode();
            if (flowMapper.completeReceipt(orderId, purchasing, status, today) != 1) {
                throw new BusinessException("采购单状态已变更，请刷新后重试");
            }
        }

        List<PurchaseReceiptView.Batch> recordedBatches = new ArrayList<>();
        for (ReceivingLine line : plan.batches()) {
            List<String> numbers = receiveBatch(orderId, order, line, today);
            recordedBatches.add(new PurchaseReceiptView.Batch(line.lineId(), line.producedAt(),
                    line.accepted(), line.rejected(), line.rejectionReason(), numbers));
        }

        PurchaseReceiptRow receipt = new PurchaseReceiptRow();
        receipt.setOrderId(orderId);
        receipt.setReceiptKey(receiptKey);
        receipt.setRequestHash(requestHash);
        receipt.setReceivedAt(receivedAt);
        receipt.setReceivedBy(BusinessActor.currentId());
        receipt.setOrderStatus(status);
        receipt.setBatchesJson(writeReceiptJson(recordedBatches));
        if (flowMapper.insertReceipt(receipt) != 1) {
            throw new BusinessException("收货记录保存失败，请重试");
        }
        return receiptResult(order, new PurchaseReceiptView(receipt.getId(), receivedAt,
                receipt.getReceivedBy(), status, recordedBatches));
    }

    private List<String> receiveBatch(Long orderId, PurchaseOrder order, ReceivingLine line, LocalDate today) {
        List<String> equipmentNumbers = new ArrayList<>();
        for (int i = 0; i < line.accepted(); i++) {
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
            detail.put("orderLineId", line.lineId());
            detail.put("modelCode", line.modelCode());
            eventService.record(item.getId(), LifecycleEventTypeEnum.CREATED,
                    null, EquipmentStatusEnum.PENDING_INBOUND, detail);
            itemService.inbound(item.getId());
            equipmentNumbers.add(item.getEquipmentNo());
        }
        if (line.accepted() > 0 && flowMapper.addInboundQuantity(line.lineId(), line.accepted()) != 1) {
            throw new BusinessException("采购单明细已变更，收货未完成，请刷新后重试");
        }
        return equipmentNumbers;
    }

    private Map<String, Object> receiptResult(PurchaseOrder order, PurchaseReceiptView receipt) {
        List<String> equipmentNumbers = receipt.batches().stream()
                .flatMap(batch -> batch.equipmentNumbers().stream()).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderNumber", order.getOrderNumber());
        result.put("generated", equipmentNumbers.size());
        result.put("equipmentNumbers", equipmentNumbers);
        result.put("status", receipt.orderStatus());
        result.put("receiptId", receipt.id());
        result.put("rejected", receipt.batches().stream().mapToLong(PurchaseReceiptView.Batch::rejectedQuantity).sum());
        return result;
    }

    private String receiptKey(PurchaseReceiveRequest request) {
        if (request == null || request.batches() == null && request.receiptKey() == null) {
            return null;
        }
        if (request.lines() != null || request.batches() == null || request.batches().isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请使用一种收货格式并至少填写一个批次");
        }
        if (request.receiptKey() == null || !request.receiptKey().matches("[A-Za-z0-9._:-]{1,64}")) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "收货请求编号格式不正确");
        }
        return request.receiptKey();
    }

    private List<PurchaseReceiveRequest.Batch> legacyBatches(List<OrderLine> lines, PurchaseReceiveRequest request,
                                                            LocalDate today) {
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

        List<PurchaseReceiveRequest.Batch> batches = new ArrayList<>();
        for (OrderLine line : lines) {
            int remaining = remaining(line);
            if (remaining <= 0) {
                continue;
            }
            LocalDate producedAt = productionDates.remove(line.getId());
            if (producedAt == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "缺少采购单明细的生产日期：" + line.getId());
            }
            batches.add(new PurchaseReceiveRequest.Batch(line.getId(), producedAt, remaining, 0, null));
        }
        if (!productionDates.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "生产日期只能对应本单的待收货明细");
        }
        return batches;
    }

    private ReceiptPlan prepareReceipt(List<OrderLine> lines, List<PurchaseReceiveRequest.Batch> batches, LocalDate today) {
        Map<Long, OrderLine> orderLines = new HashMap<>();
        lines.forEach(line -> orderLines.put(line.getId(), line));
        Map<Long, Long> deliveredByLine = new HashMap<>();
        Map<Long, Integer> acceptedByLine = new HashMap<>();
        Map<Long, EquipmentModel> models = new HashMap<>();
        List<ReceivingLine> prepared = new ArrayList<>();

        for (PurchaseReceiveRequest.Batch batch : batches) {
            OrderLine line = batch == null ? null : orderLines.get(batch.lineId());
            if (line == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "收货批次必须对应本采购单的明细");
            }
            int accepted = batch.acceptedQuantity() == null ? 0 : batch.acceptedQuantity();
            int rejected = batch.rejectedQuantity() == null ? 0 : batch.rejectedQuantity();
            if (accepted < 0 || rejected < 0 || accepted == 0 && rejected == 0) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "请填写本批次入库或拒收的正整数数量");
            }
            long delivered = deliveredByLine.merge(line.getId(), (long) accepted + rejected, Long::sum);
            if (delivered > remaining(line)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "到货数量超过明细待收数量：" + line.getId());
            }
            acceptedByLine.merge(line.getId(), accepted, Integer::sum);
            String reason = batch.rejectionReason() == null ? "" : batch.rejectionReason().strip();
            if (rejected > 0 && (reason.isEmpty() || reason.codePointCount(0, reason.length()) > 500)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "拒收时请填写 1 到 500 字的退回原因");
            }

            LocalDate produced = batch.producedAt();
            if (accepted > 0 && produced == null || produced != null && produced.isAfter(today)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "入库须填写生产日期，且不得晚于收货日：" + line.getId());
            }
            LocalDate expires = null;
            String modelCode = null;
            if (accepted > 0) {
                EquipmentModel model = models.computeIfAbsent(line.getModelId(), modelService::getById);
                if (model == null) {
                    throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "采购行引用的型号不存在：" + line.getModelId());
                }
                expires = expirationDate(model, produced);
                if (expires.isBefore(today)) {
                    throw new BusinessException(ResultCode.PARAM_ERROR, "器材已超过使用年限，无法入库：" + line.getId());
                }
                modelCode = model.getModelCode();
            }
            prepared.add(new ReceivingLine(line.getId(), line.getModelId(), modelCode, accepted, rejected,
                    produced, expires, rejected == 0 ? null : reason));
        }

        boolean complete = lines.stream().allMatch(line -> remaining(line) == acceptedByLine.getOrDefault(line.getId(), 0));
        return new ReceiptPlan(prepared, complete);
    }

    private int remaining(OrderLine line) {
        return line.getQuantity() - (line.getInboundQuantity() == null ? 0 : line.getInboundQuantity());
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

    private String writeReceiptJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("无法编码收货记录", failure);
        }
    }

    private String requestHash(List<PurchaseReceiveRequest.Batch> batches) {
        try {
            byte[] content = writeReceiptJson(batches).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private PurchaseReceiptView receiptView(PurchaseReceiptRow row) {
        try {
            List<PurchaseReceiptView.Batch> batches = json.readValue(row.getBatchesJson(), new TypeReference<>() { });
            return new PurchaseReceiptView(row.getId(), row.getReceivedAt(), row.getReceivedBy(),
                    row.getOrderStatus(), batches);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("无法读取收货记录", failure);
        }
    }

    private record ReceiptPlan(List<ReceivingLine> batches, boolean complete) { }

    private record ReceivingLine(Long lineId, Long modelId, String modelCode, int accepted, int rejected,
                                 LocalDate producedAt, LocalDate expireAt, String rejectionReason) {
    }

    // ============================================================

    private PurchaseOrder requireOrder(PurchaseOrder order) {
        if (order == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "采购单不存在");
        }
        var scope = BusinessDataScope.current();
        if (scope.restricted()) {
            PurchaseRequest request = order.getRequestId() == null ? null : requestMapper.selectById(order.getRequestId());
            scope.requireLocation(request == null ? null : request.getTargetLocationId());
        }
        return order;
    }
    // 内部方法
    // ============================================================

    private PurchaseRequest requireRequest(Long id) {
        PurchaseRequest request = requestMapper.selectById(id);
        if (request == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "采购申请不存在");
        }
        BusinessDataScope.current().requireLocation(request.getTargetLocationId());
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

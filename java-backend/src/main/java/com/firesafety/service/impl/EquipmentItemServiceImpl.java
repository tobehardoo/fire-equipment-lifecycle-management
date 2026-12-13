package com.firesafety.service.impl;

import com.firesafety.auth.BusinessAudit;
import com.firesafety.auth.BusinessDataScope;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.ComplianceRisk;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.enums.TodoTypeEnum;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.EquipmentDetail;
import com.firesafety.dto.EquipmentItemView;
import com.firesafety.dto.MaintenanceFinishRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.entity.LifecycleEvent;
import com.firesafety.entity.MaintenanceRecord;
import com.firesafety.entity.PlacementLocation;
import com.firesafety.entity.Todo;
import com.firesafety.mapper.EquipmentItemMapper;
import com.firesafety.mapper.LifecycleEventMapper;
import com.firesafety.mapper.MaintenanceRecordMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.PlacementLocationService;
import com.firesafety.service.TodoService;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 器材个体服务实现。
 *
 * <p>每次状态变更严格走三步：校验跃迁 → 乐观锁更新 → 写履历事件。
 * 三步在同一事务内，任何一步失败都整体回滚——不存在"状态改了但没留痕"的中间态。
 */
@Service
public class EquipmentItemServiceImpl extends ServiceImpl<EquipmentItemMapper, EquipmentItem>
        implements EquipmentItemService {

    private final LifecycleEventMapper eventMapper;
    private final MaintenanceRecordMapper maintenanceMapper;
    private final LifecycleEventService eventService;
    private final EquipmentModelService modelService;
    private final PlacementLocationService locationService;
    private final TodoService todoService;

    public EquipmentItemServiceImpl(LifecycleEventMapper eventMapper,
                                    MaintenanceRecordMapper maintenanceMapper,
                                    LifecycleEventService eventService,
                                    EquipmentModelService modelService,
                                    PlacementLocationService locationService,
                                    TodoService todoService) {
        this.eventMapper = eventMapper;
        this.maintenanceMapper = maintenanceMapper;
        this.eventService = eventService;
        this.modelService = modelService;
        this.locationService = locationService;
        this.todoService = todoService;
    }

    /**
     * 台账默认顺序：风险越紧急越靠前；同风险按剩余天数升序（无应做处置的排最后）；
     * 最后按编号兜底，保证翻页稳定。
     */
    private static final Comparator<EquipmentItemView> LEDGER_ORDER = Comparator
            .comparingInt((EquipmentItemView row) -> ComplianceRisk.ofCode(row.getRiskLevel()).getSeverity())
            .thenComparingLong(row -> row.getDaysToDue() == null ? Long.MAX_VALUE : row.getDaysToDue())
            .thenComparing(row -> row.getEquipmentNo() == null ? "" : row.getEquipmentNo());

    /**
     * 由状态机的 allowedTargets() 推导可执行动作，前端不再按状态自己写一份。
     *
     * <p>刻意不给待报废器材"回到在用"的入口：那条跃迁在业务上的含义是"复检合格"，
     * 而启用的定义是履历起点（CONTEXT.md），两者不是一回事，混用会让履历读不通。
     */
    private static List<String> allowedActionsOf(EquipmentItem item) {
        EquipmentStatusEnum current = item.currentStatus();
        if (current == null) {
            return List.of();
        }
        if (item.hasInspectionHold()) {
            return current == EquipmentStatusEnum.PENDING_SCRAP ? List.of("scrap") : List.of();
        }
        Set<EquipmentStatusEnum> targets = current.allowedTargets();
        List<String> actions = new ArrayList<>();
        if (current == EquipmentStatusEnum.IN_STOCK && targets.contains(EquipmentStatusEnum.IN_USE)) {
            actions.add("enable");
        }
        if (current == EquipmentStatusEnum.IN_USE) {
            // 调拨不改变阶段，不在 allowedTargets 里，单独判定
            actions.add("transfer");
        }
        if (targets.contains(EquipmentStatusEnum.UNDER_MAINTENANCE)) {
            actions.add("startMaintenance");
        }
        if (current == EquipmentStatusEnum.UNDER_MAINTENANCE
                && targets.contains(EquipmentStatusEnum.IN_USE)) {
            actions.add("finishMaintenance");
        }
        if (targets.contains(EquipmentStatusEnum.PENDING_SCRAP)) {
            actions.add("pendingScrap");
        }
        if (targets.contains(EquipmentStatusEnum.SCRAPPED)) {
            actions.add("scrap");
        }
        return actions;
    }

    @Override
    public PageResult<EquipmentItemView> pageItems(long current, long size, String keyword,
                                                   Long modelId, Long locationId, Integer status,
                                                   String riskLevel) {
        return pageItems(current, size, keyword, modelId, locationId, status, riskLevel, null, null, null);
    }

    @Override
    public PageResult<EquipmentItemView> pageItems(long current, long size, String keyword,
                                                   Long modelId, Long locationId, Integer status,
                                                   String riskLevel, Integer dueWindow,
                                                   Boolean includeUnassigned, List<Long> scopedLocationIds) {
        String wantedRisk = StringUtils.hasText(riskLevel) ? riskLevel.trim() : null;
        if (wantedRisk != null && !ComplianceRisk.isCode(wantedRisk)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "未知的风险等级：" + riskLevel);
        }
        if (dueWindow != null && dueWindow <= 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "到期窗口天数必须大于 0");
        }

        LocalDate today = LocalDate.now();
        BusinessDataScope authScope = BusinessDataScope.current();
        List<Long> effectiveLocations = scopedLocationIds != null
                ? scopedLocationIds
                : (authScope.restricted() ? authScope.locationIds() : null);

        List<EquipmentItemView> rows = effectiveLocations != null
                ? baseMapper.selectViewListInLocations(keyword, modelId, locationId, status, effectiveLocations)
                : baseMapper.selectViewList(keyword, modelId, locationId, status);

        if (Boolean.FALSE.equals(includeUnassigned) && effectiveLocations != null) {
            rows.removeIf(row -> row.getLocationId() == null);
        }
        for (EquipmentItemView row : rows) {
            row.setRiskLevel(ComplianceRisk.classify(row, today, Todo.ALERT_WINDOW_DAYS).getCode());
            row.setDaysToDue(ComplianceRisk.daysToDue(row, today));
            row.setAllowedActions(allowedActionsOf(row));
        }
        if (wantedRisk != null) {
            final String risk = wantedRisk;
            rows.removeIf(row -> !risk.equals(row.getRiskLevel()));
        }
        if (dueWindow != null) {
            rows.removeIf(row -> row.getDaysToDue() == null
                    || row.getDaysToDue() < 0
                    || row.getDaysToDue() > dueWindow);
        }
        rows.sort(LEDGER_ORDER);

        // 先给 size 封顶再算 offset：否则 current/size 取极大值相乘会 long 溢出成负数，
        // subList(-2,...) 直接把分页接口打成 500。
        long pageSize = Math.min(size > 0 ? size : 10, 200);
        long pageNo = current > 0 ? current : 1;
        int totalRows = rows.size();
        if (pageNo - 1 > totalRows / pageSize) {
            return PageResult.of(pageNo, pageSize, (long) totalRows, List.of());
        }
        long offset = (pageNo - 1) * pageSize;
        int from = (int) offset;
        int to = (int) Math.min(offset + pageSize, totalRows);
        return PageResult.of(pageNo, pageSize, (long) totalRows, new ArrayList<>(rows.subList(from, to)));
    }

    @Override
    public EquipmentDetail getDetail(Long id) {
        EquipmentItem item = getById(id);
        if (item == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材不存在");
        }
        requireVisibleItem(item);

        EquipmentModel model = modelService.getById(item.getModelId());
        PlacementLocation location = item.getLocationId() == null
                ? null
                : locationService.getById(item.getLocationId());

        // 详情与台账必须给同一套派生字段，否则同一台器材在两个界面会显示不同的风险等级。
        EquipmentItemView view = new EquipmentItemView();
        BeanUtils.copyProperties(item, view);
        view.setModelName(model == null ? null : model.getName());
        view.setLocationName(location == null ? null : location.getName());
        LocalDate today = LocalDate.now();
        view.setRiskLevel(ComplianceRisk.classify(view, today, Todo.ALERT_WINDOW_DAYS).getCode());
        view.setDaysToDue(ComplianceRisk.daysToDue(view, today));
        view.setAllowedActions(allowedActionsOf(view));

        EquipmentDetail detail = new EquipmentDetail();
        detail.setItem(view);
        detail.setModel(model);
        detail.setLocation(location);

        LambdaQueryWrapper<LifecycleEvent> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(LifecycleEvent::getItemId, id).orderByAsc(LifecycleEvent::getOccurredAt);
        detail.setEvents(eventMapper.selectList(wrapper));
        return detail;
    }

    @Override
    public long countAvailable(Long modelId, Long locationId) {
        if (modelId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "型号ID不能为空");
        }
        BusinessDataScope scope = BusinessDataScope.current();
        return baseMapper.countAvailableInLocations(modelId, locationId, scope.restricted() ? scope.locationIds() : null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem inbound(Long id) {
        EquipmentItem item = requireItem(id);
        return transition(item, EquipmentStatusEnum.IN_STOCK, LifecycleEventTypeEnum.INBOUND,
                Map.of(), target -> {
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem enable(Long id, Long locationId) {
        PlacementLocation location = requireLocation(locationId);
        EquipmentItem item = requireItem(id);
        requireVisibleItem(item);
        BusinessAudit.linkEquipment(id);
        requireNoInspectionHold(item);

        return transition(item, EquipmentStatusEnum.IN_USE, LifecycleEventTypeEnum.ENABLED,
                Map.of("locationCode", location.getLocationCode()),
                target -> {
                    target.setLocationId(locationId);
                    target.setEnabledAt(LocalDateTime.now());
                    applyCycles(target);
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem transfer(Long id, Long locationId) {
        PlacementLocation location = requireLocation(locationId);
        EquipmentItem item = requireScopedItem(id);
        requireNoInspectionHold(item);

        // 调拨不改变阶段，因此不走跃迁校验，但必须限制在用器材
        if (item.currentStatus() != EquipmentStatusEnum.IN_USE) {
            throw new BusinessException("只有「在用」器材可以调拨，当前为「"
                    + statusLabel(item) + "」");
        }
        if (locationId.equals(item.getLocationId())) {
            throw new BusinessException("目标点位与当前点位相同，无需调拨");
        }

        EquipmentStatusEnum current = item.currentStatus();
        Long fromLocationId = item.getLocationId();

        item.setLocationId(locationId);
        persist(item);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fromLocationId", fromLocationId);
        detail.put("toLocationCode", location.getLocationCode());
        eventService.record(item.getId(), LifecycleEventTypeEnum.TRANSFERRED, current, current, detail);
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem startMaintenance(Long id, String reason) {
        EquipmentItem item = requireScopedItem(id);
        requireNoInspectionHold(item);
        return startMaintenance(item, reason);
    }

    private EquipmentItem startMaintenance(EquipmentItem item, String reason) {
        return transition(item, EquipmentStatusEnum.UNDER_MAINTENANCE,
                LifecycleEventTypeEnum.MAINTENANCE_STARTED,
                reason == null ? Map.of() : Map.of("reason", reason),
                target -> {
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem finishMaintenance(Long id, MaintenanceFinishRequest request) {
        EquipmentItem item = requireScopedItem(id);
        requireNoInspectionHold(item);
        return finishMaintenance(item, request, EquipmentStatusEnum.IN_USE);
    }

    private EquipmentItem finishMaintenance(EquipmentItem item, MaintenanceFinishRequest request,
                                            EquipmentStatusEnum target) {
        if (item.currentStatus() != EquipmentStatusEnum.UNDER_MAINTENANCE) {
            throw new BusinessException("只有「维保中」器材可以完成维保，当前为「" + statusLabel(item) + "」");
        }
        if (item.getLocationId() == null) {
            throw new BusinessException("器材未绑定点位，无法恢复在用");
        }

        item.setLastMaintenanceAt(LocalDateTime.now());
        EquipmentModel model = modelService.getById(item.getModelId());
        if (model != null && model.requiresMaintenance()) {
            item.setNextMaintenanceAt(item.getLastMaintenanceAt().toLocalDate()
                    .plusDays(model.getMaintenanceCycleDays()));
        }
        item.setStatus(target.getCode());
        persist(item);

        // 先更新器材再写记录，这样记录上的"下次到期日"与器材上的值天然一致
        MaintenanceRecord record = null;
        if (request != null) {
            record = new MaintenanceRecord();
            record.setItemId(item.getId());
            record.setMaintenanceType(request.getMaintenanceType() == null
                    ? MaintenanceRecord.TYPE_OTHER : request.getMaintenanceType());
            record.setPerformedAt(item.getLastMaintenanceAt());
            record.setVendor(request.getVendor());
            record.setCost(request.getCost());
            record.setReportPath(request.getReportPath());
            record.setOperatorId(request.getOperatorId());
            record.setNextDueAt(item.getNextMaintenanceAt());
            maintenanceMapper.insert(record);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        if (record != null) {
            detail.put("recordId", record.getId());
            detail.put("maintenanceType", record.getMaintenanceType());
        }
        eventService.record(item.getId(), LifecycleEventTypeEnum.MAINTAINED, EquipmentStatusEnum.UNDER_MAINTENANCE,
                target, detail);

        // 维保做完，对应的维保待办自然消失
        todoService.closePending(item.getId(), TodoTypeEnum.MAINTENANCE.getCode(),
                request == null ? null : request.getOperatorId());
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem completeInspection(Long id) {
        EquipmentItem item = requireScopedItem(id);
        requireNoInspectionHold(item);
        EquipmentStatusEnum current = item.currentStatus();
        if (current != EquipmentStatusEnum.IN_USE) {
            throw new BusinessException("只有「在用」器材需要巡检，当前为「"
                    + statusLabel(item) + "」");
        }

        advanceInspectionDate(item);
        persist(item);
        return item;
    }

    private void advanceInspectionDate(EquipmentItem item) {
        LocalDateTime inspectedAt = LocalDateTime.now();
        item.setLastInspectionAt(inspectedAt);
        EquipmentModel model = modelService.getById(item.getModelId());
        if (model != null && !model.isInspectionExempt()) {
            item.setNextInspectionAt(inspectedAt.toLocalDate().plusDays(model.getInspectionCycleDays()));
        }
    }

    @Override
    public void holdForInspectionRemediation(EquipmentItem item) {
        requireNoInspectionHold(item);
        item.setInspectionHold(true);
        persist(item);
    }

    @Override
    public void startRemediationMaintenance(EquipmentItem item, String reason) {
        requireInspectionHold(item);
        if (item.currentStatus() != EquipmentStatusEnum.UNDER_MAINTENANCE) {
            startMaintenance(item, reason);
        }
    }

    @Override
    public void finishRemediationMaintenance(EquipmentItem item, MaintenanceFinishRequest request) {
        requireInspectionHold(item);
        finishMaintenance(item, request, EquipmentStatusEnum.UNDER_MAINTENANCE);
    }

    @Override
    public void releaseAfterReinspection(EquipmentItem item) {
        requireInspectionHold(item);
        if (item.getLocationId() == null) {
            throw new BusinessException("器材未绑定点位，无法恢复在用");
        }
        if (item.isBeyondServiceLife(LocalDate.now())) {
            throw new BusinessException("器材已超过报废期限，无法恢复在用");
        }
        if (item.currentStatus() != EquipmentStatusEnum.IN_USE) {
            requireTransition(item, EquipmentStatusEnum.IN_USE);
        }
        item.setStatus(EquipmentStatusEnum.IN_USE.getCode());
        item.setInspectionHold(false);
        advanceInspectionDate(item);
        persist(item);
    }

    @Override
    public void referRemediationToScrap(EquipmentItem item, String reason, Long operatorId) {
        requireInspectionHold(item);
        markPendingScrap(item, reason, operatorId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem markPendingScrap(Long id, String reason) {
        return markPendingScrap(id, reason, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem markPendingScrap(Long id, String reason, Long operatorId) {
        EquipmentItem item = requireItem(id);
        requireVisibleItem(item);
        BusinessAudit.linkEquipment(id);
        requireNoInspectionHold(item);
        return markPendingScrap(item, reason, operatorId);
    }

    private EquipmentItem markPendingScrap(EquipmentItem item, String reason, Long operatorId) {
        EquipmentItem updated = transition(item, EquipmentStatusEnum.PENDING_SCRAP,
                LifecycleEventTypeEnum.PENDING_SCRAP,
                reason == null ? Map.of() : Map.of("reason", reason),
                target -> {
                });
        // 进入报废流程后不再产生新的检验/维保待办；旧的也必须一并关闭，
        // 否则角标与列表里会留下永远处理不掉的"僵尸待办"。
        closeScrapRelatedTodos(item.getId(), operatorId);
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem scrap(Long id, String reason) {
        EquipmentItem item = requireScopedItem(id);

        EquipmentItem updated = transition(item, EquipmentStatusEnum.SCRAPPED,
                LifecycleEventTypeEnum.SCRAPPED,
                reason == null ? Map.of() : Map.of("reason", reason),
                target -> {
                    // 报废后不再归属任何点位；最后位置记在履历里，供追溯
                    target.setLocationId(null);
                    target.setInspectionHold(false);
                    target.setNextInspectionAt(null);
                    target.setNextMaintenanceAt(null);
                });
        closeScrapRelatedTodos(id, null);
        return updated;
    }

    /** 报废终点同时关闭三类待办：检验、维保与超龄未报废。 */
    private void closeScrapRelatedTodos(Long itemId, Long operatorId) {
        todoService.closePending(itemId, TodoTypeEnum.INSPECTION.getCode(), operatorId);
        todoService.closePending(itemId, TodoTypeEnum.MAINTENANCE.getCode(), operatorId);
        todoService.closePending(itemId, TodoTypeEnum.SCRAP.getCode(), operatorId);
    }

    // ============================================================
    // 内部方法
    // ============================================================

    /**
     * 统一的状态变更：校验 → 更新 → 留痕。
     */
    private EquipmentItem transition(EquipmentItem item, EquipmentStatusEnum target,
                                     LifecycleEventTypeEnum eventType,
                                     Map<String, Object> detail,
                                     Consumer<EquipmentItem> mutation) {
        EquipmentStatusEnum current = requireTransition(item, target);

        mutation.accept(item);
        item.setStatus(target.getCode());
        persist(item);

        eventService.record(item.getId(), eventType, current, target, detail);
        return item;
    }

    /**
     * 校验跃迁是否合法，返回变更前阶段。
     */
    private EquipmentStatusEnum requireTransition(EquipmentItem item, EquipmentStatusEnum target) {
        EquipmentStatusEnum current = item.currentStatus();
        if (current == null) {
            throw new BusinessException("器材当前状态码非法：" + item.getStatus());
        }
        if (!current.canTransitionTo(target)) {
            throw new BusinessException("不允许从「" + current.getDescription()
                    + "」变更为「" + target.getDescription() + "」");
        }
        return current;
    }

    /**
     * 带乐观锁的更新。更新行数为 0 说明版本已被其他请求推进。
     */
    private void persist(EquipmentItem item) {
        if (baseMapper.updateById(item) == 0) {
            throw new BusinessException("器材已被其他操作修改，请刷新后重试");
        }
    }

    /**
     * 按型号周期推导下次检验与维保日期。
     *
     * <p>型号缺失时不猜默认值：宁可留空让到期引擎跳过，也不要造一个假的到期日。
     */
    private void applyCycles(EquipmentItem item) {
        EquipmentModel model = modelService.getById(item.getModelId());
        if (model == null) {
            return;
        }
        LocalDate today = LocalDate.now();
        if (!model.isInspectionExempt()) {
            item.setNextInspectionAt(today.plusDays(model.getInspectionCycleDays()));
        }
        if (model.requiresMaintenance()) {
            item.setNextMaintenanceAt(today.plusDays(model.getMaintenanceCycleDays()));
        }
    }

    private EquipmentItem requireItem(Long id) {
        EquipmentItem item = getById(id);
        if (item == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材不存在");
        }
        return item;
    }

    private EquipmentItem requireScopedItem(Long id) {
        EquipmentItem item = requireItem(id);
        BusinessDataScope.current().requireLocation(item.getLocationId());
        BusinessAudit.linkEquipment(id);
        return item;
    }

    private void requireVisibleItem(EquipmentItem item) {
        var scope = BusinessDataScope.current();
        if (!scope.restricted()) {
            return;
        }
        Long point = item.getLocationId();
        if (point == null && item.currentStatus() == EquipmentStatusEnum.IN_STOCK
                && item.getPurchaseOrderId() != null) {
            point = baseMapper.selectStockTargetLocation(item.getPurchaseOrderId());
        }
        scope.requireLocation(point);
    }

    private void requireNoInspectionHold(EquipmentItem item) {
        if (item.hasInspectionHold()) {
            throw new BusinessException("器材已因巡检异常停用，请通过整改页面处理");
        }
    }

    private void requireInspectionHold(EquipmentItem item) {
        if (!item.hasInspectionHold()) {
            throw new BusinessException("器材当前没有待处置的巡检异常");
        }
    }

    private PlacementLocation requireLocation(Long locationId) {
        if (locationId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "点位ID不能为空");
        }
        BusinessDataScope.current().requireLocation(locationId);
        PlacementLocation location = locationService.getById(locationId);
        if (location == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "点位不存在");
        }
        return location;
    }

    private String statusLabel(EquipmentItem item) {
        EquipmentStatusEnum status = item.currentStatus();
        return status == null ? String.valueOf(item.getStatus()) : status.getDescription();
    }
}

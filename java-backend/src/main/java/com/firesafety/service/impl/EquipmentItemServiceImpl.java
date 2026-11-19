package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.enums.TodoTypeEnum;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.EquipmentDetail;
import com.firesafety.dto.MaintenanceFinishRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.entity.LifecycleEvent;
import com.firesafety.entity.MaintenanceRecord;
import com.firesafety.entity.PlacementLocation;
import com.firesafety.mapper.EquipmentItemMapper;
import com.firesafety.mapper.LifecycleEventMapper;
import com.firesafety.mapper.MaintenanceRecordMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.PlacementLocationService;
import com.firesafety.service.TodoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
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

    @Override
    public Page<EquipmentItem> pageItems(Page<EquipmentItem> page, String keyword,
                                        Long modelId, Long locationId, Integer status) {
        LambdaQueryWrapper<EquipmentItem> wrapper = new LambdaQueryWrapper<>();

        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(EquipmentItem::getEquipmentNo, keyword)
                    .or()
                    .like(EquipmentItem::getSerialNo, keyword));
        }
        if (modelId != null) {
            wrapper.eq(EquipmentItem::getModelId, modelId);
        }
        if (locationId != null) {
            wrapper.eq(EquipmentItem::getLocationId, locationId);
        }
        if (status != null) {
            wrapper.eq(EquipmentItem::getStatus, status);
        }

        wrapper.orderByAsc(EquipmentItem::getStatus)
                .orderByAsc(EquipmentItem::getEquipmentNo);

        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    public EquipmentDetail getDetail(Long id) {
        EquipmentItem item = getById(id);
        if (item == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材不存在");
        }

        EquipmentDetail detail = new EquipmentDetail();
        detail.setItem(item);
        detail.setModel(modelService.getById(item.getModelId()));
        detail.setLocation(item.getLocationId() == null ? null : locationService.getById(item.getLocationId()));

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
        return baseMapper.countByModelAndStatus(modelId, EquipmentStatusEnum.IN_USE.getCode(), locationId);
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
        EquipmentItem item = requireItem(id);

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
        EquipmentItem item = requireItem(id);
        return transition(item, EquipmentStatusEnum.UNDER_MAINTENANCE,
                LifecycleEventTypeEnum.MAINTENANCE_STARTED,
                reason == null ? Map.of() : Map.of("reason", reason),
                target -> {
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem finishMaintenance(Long id, MaintenanceFinishRequest request) {
        EquipmentItem item = requireItem(id);
        EquipmentStatusEnum current = requireTransition(item, EquipmentStatusEnum.IN_USE);

        item.setLastMaintenanceAt(LocalDateTime.now());
        applyCycles(item);
        item.setStatus(EquipmentStatusEnum.IN_USE.getCode());
        persist(item);

        // 先更新器材再写记录，这样记录上的"下次到期日"与器材上的值天然一致
        MaintenanceRecord record = null;
        if (request != null) {
            record = new MaintenanceRecord();
            record.setItemId(id);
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
        eventService.record(id, LifecycleEventTypeEnum.MAINTAINED, current,
                EquipmentStatusEnum.IN_USE, detail);

        // 维保做完，对应的维保待办自然消失
        todoService.closePending(id, TodoTypeEnum.MAINTENANCE.getCode());
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem completeInspection(Long id) {
        EquipmentItem item = requireItem(id);
        EquipmentStatusEnum current = item.currentStatus();
        if (current != EquipmentStatusEnum.IN_USE) {
            throw new BusinessException("只有「在用」器材需要巡检，当前为「"
                    + statusLabel(item) + "」");
        }

        item.setLastInspectionAt(LocalDateTime.now());
        EquipmentModel model = modelService.getById(item.getModelId());
        if (model != null && !model.isInspectionExempt()) {
            item.setNextInspectionAt(LocalDate.now().plusDays(model.getInspectionCycleDays()));
        }
        persist(item);
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem markPendingScrap(Long id, String reason) {
        EquipmentItem item = requireItem(id);
        return transition(item, EquipmentStatusEnum.PENDING_SCRAP,
                LifecycleEventTypeEnum.PENDING_SCRAP,
                reason == null ? Map.of() : Map.of("reason", reason),
                target -> {
                });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EquipmentItem scrap(Long id, String reason) {
        EquipmentItem item = requireItem(id);

        return transition(item, EquipmentStatusEnum.SCRAPPED, LifecycleEventTypeEnum.SCRAPPED,
                reason == null ? Map.of() : Map.of("reason", reason),
                target -> {
                    // 报废后不再归属任何点位；最后位置记在履历里，供追溯
                    target.setLocationId(null);
                    target.setNextInspectionAt(null);
                    target.setNextMaintenanceAt(null);
                });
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

    private PlacementLocation requireLocation(Long locationId) {
        if (locationId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "点位ID不能为空");
        }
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

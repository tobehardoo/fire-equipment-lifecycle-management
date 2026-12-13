package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.auth.BusinessAudit;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.enums.TodoTypeEnum;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.InspectionRecord;
import com.firesafety.entity.Todo;
import com.firesafety.mapper.InspectionRecordMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.InspectionEvidence;
import com.firesafety.service.InspectionRemediationService;
import com.firesafety.service.InspectionService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.TodoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 巡检服务实现。
 */
@Service
public class InspectionServiceImpl extends ServiceImpl<InspectionRecordMapper, InspectionRecord>
        implements InspectionService {

    private final EquipmentItemService itemService;
    private final LifecycleEventService eventService;
    private final TodoService todoService;
    private final InspectionRemediationService remediationService;

    public InspectionServiceImpl(EquipmentItemService itemService,
                                 LifecycleEventService eventService,
                                 TodoService todoService,
                                 InspectionRemediationService remediationService) {
        this.itemService = itemService;
        this.eventService = eventService;
        this.todoService = todoService;
        this.remediationService = remediationService;
    }

    @Override
    public Page<InspectionRecord> pageRecords(Page<InspectionRecord> page, Long itemId, Integer result, Long todoId) {
        return pageRecords(page, itemId, result, todoId, null);
    }

    @Override
    public Page<InspectionRecord> pageRecords(Page<InspectionRecord> page, Long itemId, Integer result,
                                              Long todoId, List<Long> scopedLocationIds) {
        LambdaQueryWrapper<InspectionRecord> wrapper = new LambdaQueryWrapper<>();
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        if (effective != null) {
            if (effective.isEmpty()) {
                return page;
            }
            String locations = IntStream.range(0, effective.size())
                    .mapToObj(index -> "{" + index + "}")
                    .collect(Collectors.joining(", "));
            wrapper.apply("item_id IN (SELECT id FROM equipment_item WHERE deleted = 0 AND location_id IN ("
                    + locations + "))", effective.toArray());
        }
        if (itemId != null) {
            wrapper.eq(InspectionRecord::getItemId, itemId);
        }
        if (result != null) {
            wrapper.eq(InspectionRecord::getResult, result);
        }
        if (todoId != null) wrapper.eq(InspectionRecord::getTodoId, todoId);
        wrapper.orderByDesc(InspectionRecord::getInspectedAt, InspectionRecord::getId);
        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    public InspectionRecord getRecord(Long id) {
        var record = getById(id);
        if (record != null && BusinessDataScope.current().restricted()) {
            var item = itemService.getById(record.getItemId());
            BusinessDataScope.current().requireLocation(item == null ? null : item.getLocationId());
        }
        return record;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InspectionRecord submit(InspectionRequest request) {
        if (request.getItemId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "器材ID不能为空");
        }
        Integer result = request.getResult();
        if (result == null
                || (result != InspectionRecord.RESULT_NORMAL && result != InspectionRecord.RESULT_ABNORMAL)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "巡检结果只能为 1（正常）或 2（异常）");
        }
        String anomalyDescription = request.getAnomalyDesc();
        if (anomalyDescription != null && anomalyDescription.codePointCount(0, anomalyDescription.length()) > 500) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "异常描述不能超过 500 个字符");
        }
        boolean abnormal = result == InspectionRecord.RESULT_ABNORMAL;
        var evidence = InspectionEvidence.decode(request.getPhotoBase64());
        if (!abnormal && evidence != null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择异常结论后上传现场照片");
        }

        // 与同台器材的巡检提交及其他生命周期写入串行，锁定后才能判断待办是否仍待处理。
        EquipmentItem item = itemService.getOne(new LambdaQueryWrapper<EquipmentItem>()
                .eq(EquipmentItem::getId, request.getItemId())
                .last("FOR UPDATE"));
        if (item == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材不存在");
        }
        BusinessDataScope.current().requireLocation(item.getLocationId());
        BusinessAudit.linkEquipment(item.getId());
        if (item.currentStatus() != EquipmentStatusEnum.IN_USE) {
            throw new BusinessException("只有在用器材需要巡检，当前为「"
                    + (item.currentStatus() == null ? item.getStatus()
                    : item.currentStatus().getDescription()) + "」");
        }

        if (abnormal && !StringUtils.hasText(anomalyDescription)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "判定异常时必须填写异常描述");
        }

        // 先找出待关闭的检验待办，让记录一落库就带着关联，省去一次回写
        Todo pendingTodo = findPendingTodo(request.getItemId(), request.getTodoId());
        if (item.hasInspectionHold()) {
            throw new BusinessException("器材已因巡检异常停用，请通过整改页面处理");
        }

        InspectionRecord record = new InspectionRecord();
        record.setItemId(request.getItemId());
        record.setInspectorId(request.getInspectorId());
        record.setInspectedAt(LocalDateTime.now());
        record.setResult(result);
        record.setAnomalyDesc(anomalyDescription);
        record.setPhotoPath(request.getPhotoPath());
        record.setSource(StringUtils.hasText(request.getSource()) ? request.getSource() : "MANUAL");
        record.setTodoId(pendingTodo == null ? null : pendingTodo.getId());
        baseMapper.insert(record);

        // 异常巡检与整改在同一事务落库，整改继续追踪处置和复验。
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("recordId", record.getId());
        detail.put("result", result);
        if (abnormal) {
            detail.put("anomalyDesc", anomalyDescription);
        }
        eventService.record(item.getId(), LifecycleEventTypeEnum.INSPECTED,
                EquipmentStatusEnum.IN_USE, EquipmentStatusEnum.IN_USE, detail);

        if (abnormal) {
            record.setRemediationId(remediationService.register(item, record, evidence));
        } else {
            itemService.completeInspection(item.getId());
        }
        todoService.closePending(item.getId(), TodoTypeEnum.INSPECTION.getCode(), record.getInspectorId());
        return record;
    }

    /**
     * 查出该器材最早的一条检验待办，用于把记录挂到待办上。
     */
    private Todo findPendingTodo(Long itemId, Long todoId) {
        if (todoId != null) {
            Todo todo = todoService.getById(todoId);
            if (todo == null || !itemId.equals(todo.getItemId())
                    || !TodoTypeEnum.INSPECTION.getCode().equals(todo.getTodoType())) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "该待办不属于此器材的巡检任务");
            }
            if (todo.isHandled()) {
                throw new BusinessException("该巡检待办已处理，请刷新后查看记录");
            }
            return todo;
        }
        LambdaQueryWrapper<Todo> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Todo::getItemId, itemId)
                .eq(Todo::getTodoType, TodoTypeEnum.INSPECTION.getCode())
                .eq(Todo::getStatus, Todo.STATUS_PENDING)
                .orderByAsc(Todo::getDueDate);
        return todoService.getOne(wrapper, false);
    }
}

package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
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
import com.firesafety.service.InspectionService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.TodoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 巡检服务实现。
 */
@Service
public class InspectionServiceImpl extends ServiceImpl<InspectionRecordMapper, InspectionRecord>
        implements InspectionService {

    private final EquipmentItemService itemService;
    private final LifecycleEventService eventService;
    private final TodoService todoService;

    public InspectionServiceImpl(EquipmentItemService itemService,
                                 LifecycleEventService eventService,
                                 TodoService todoService) {
        this.itemService = itemService;
        this.eventService = eventService;
        this.todoService = todoService;
    }

    @Override
    public Page<InspectionRecord> pageRecords(Page<InspectionRecord> page, Long itemId, Integer result) {
        LambdaQueryWrapper<InspectionRecord> wrapper = new LambdaQueryWrapper<>();
        if (itemId != null) {
            wrapper.eq(InspectionRecord::getItemId, itemId);
        }
        if (result != null) {
            wrapper.eq(InspectionRecord::getResult, result);
        }
        wrapper.orderByDesc(InspectionRecord::getInspectedAt);
        return baseMapper.selectPage(page, wrapper);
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

        // 与同台器材的巡检提交及其他生命周期写入串行，锁定后才能判断待办是否仍待处理。
        EquipmentItem item = itemService.getOne(new LambdaQueryWrapper<EquipmentItem>()
                .eq(EquipmentItem::getId, request.getItemId())
                .last("FOR UPDATE"));
        if (item == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材不存在");
        }
        if (item.currentStatus() != EquipmentStatusEnum.IN_USE) {
            throw new BusinessException("只有在用器材需要巡检，当前为「"
                    + (item.currentStatus() == null ? item.getStatus()
                    : item.currentStatus().getDescription()) + "」");
        }

        boolean abnormal = result == InspectionRecord.RESULT_ABNORMAL;
        if (abnormal && !StringUtils.hasText(anomalyDescription)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "判定异常时必须填写异常描述");
        }

        // 先找出待关闭的检验待办，让记录一落库就带着关联，省去一次回写
        Todo pendingTodo = findPendingTodo(request.getItemId(), request.getTodoId());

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

        // 一次巡检只留一条 INSPECTED 履历，异常时再追加一条 PENDING_SCRAP
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("recordId", record.getId());
        detail.put("result", result);
        if (abnormal) {
            detail.put("anomalyDesc", anomalyDescription);
        }
        eventService.record(item.getId(), LifecycleEventTypeEnum.INSPECTED,
                EquipmentStatusEnum.IN_USE, EquipmentStatusEnum.IN_USE, detail);

        if (abnormal) {
            itemService.markPendingScrap(item.getId(), "巡检异常：" + anomalyDescription, record.getInspectorId());
        } else {
            itemService.completeInspection(item.getId());
            todoService.closePending(item.getId(), TodoTypeEnum.INSPECTION.getCode(), record.getInspectorId());
        }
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

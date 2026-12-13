package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.enums.TodoTypeEnum;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.common.PageResult;
import com.firesafety.dto.TodoView;
import com.firesafety.entity.Todo;
import com.firesafety.mapper.EquipmentItemMapper;
import com.firesafety.mapper.TodoMapper;
import com.firesafety.service.TodoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/**
 * 待办服务实现。
 *
 * <p>扫描规则刻意保持窄：只看"到期"与"超龄"，不预测、不猜测。
 * 一条待办必须能回答"哪台器材、该做什么、什么时候该做完"。
 */
@Service
public class TodoServiceImpl extends ServiceImpl<TodoMapper, Todo> implements TodoService {

    private static final Logger log = LoggerFactory.getLogger(TodoServiceImpl.class);

    private final EquipmentItemMapper itemMapper;

    public TodoServiceImpl(EquipmentItemMapper itemMapper) {
        this.itemMapper = itemMapper;
    }

    @Override
    public PageResult<TodoView> pageTodos(long current, long size, Integer status, String todoType, Integer priority,
                                         boolean overdue) {
        return pageTodos(current, size, status, todoType, priority, overdue, null);
    }

    @Override
    public PageResult<TodoView> pageTodos(long current, long size, Integer status, String todoType, Integer priority,
                                          boolean overdue, List<Long> scopedLocationIds) {
        long pageSize = size > 0 ? size : 10;
        long pageNo = current > 0 ? current : 1;
        Page<TodoView> page = new Page<>(pageNo, pageSize);
        LocalDate dueBefore = overdue ? LocalDate.now() : null;
        Integer wantedStatus = overdue ? Integer.valueOf(Todo.STATUS_PENDING) : status;
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        return PageResult.from(effective != null
                ? baseMapper.selectViewPageInLocations(page, wantedStatus, todoType, priority, dueBefore, effective)
                : baseMapper.selectViewPage(page, wantedStatus, todoType, priority, dueBefore));
    }

    @Override
    public long countPending() {
        return countPending(null, null);
    }

    @Override
    public long countPending(String todoType, List<Long> scopedLocationIds) {
        var scope = BusinessDataScope.current();
        List<Long> effective = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        if (effective != null) {
            if (todoType == null) {
                return baseMapper.countPendingInLocations(effective);
            }
            return baseMapper.selectViewPageInLocations(
                    new Page<>(1, 1, true), Todo.STATUS_PENDING, todoType, null, null, effective).getTotal();
        }
        LambdaQueryWrapper<Todo> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Todo::getStatus, Todo.STATUS_PENDING);
        if (todoType != null) {
            wrapper.eq(Todo::getTodoType, todoType);
        }
        return baseMapper.selectCount(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int scanAndGenerate() {
        LocalDate today = LocalDate.now();
        LocalDate horizon = today.plusDays(Todo.ALERT_WINDOW_DAYS);

        int created = 0;

        for (EquipmentItem item : itemMapper.lockDueItems(today, horizon)) {
            EquipmentStatusEnum status = item.currentStatus();
            if (status == EquipmentStatusEnum.IN_USE) {
                if (isDueBy(item.getNextInspectionAt(), horizon)) {
                    created += upsert(item, TodoTypeEnum.INSPECTION, item.getNextInspectionAt(), today);
                }
                if (isDueBy(item.getNextMaintenanceAt(), horizon)) {
                    created += upsert(item, TodoTypeEnum.MAINTENANCE, item.getNextMaintenanceAt(), today);
                }
            }
            if (status != EquipmentStatusEnum.PENDING_SCRAP && status != EquipmentStatusEnum.SCRAPPED
                    && item.getExpireAt() != null && item.getExpireAt().isBefore(today)) {
                created += upsert(item, TodoTypeEnum.SCRAP, item.getExpireAt(), today);
            }
        }

        log.info("待办扫描完成：新增 {} 条，待处理合计 {} 条", created, countPending());
        return created;
    }

    private boolean isDueBy(LocalDate dueDate, LocalDate horizon) {
        return dueDate != null && !dueDate.isAfter(horizon);
    }

    /**
     * 幂等写入：同一器材同一类型只保留一条待处理待办。
     *
     * <p>重复扫描时只刷新档位与优先级——器材从"还有 20 天"走到"还有 3 天"，
     * 应当是那条待办变急，而不是多出一条新待办。
     */
    private int upsert(EquipmentItem item, TodoTypeEnum type, LocalDate dueDate, LocalDate today) {
        long days = ChronoUnit.DAYS.between(today, dueDate);
        Integer alertWindow = Todo.resolveAlertWindow(days);
        int priority = Todo.resolvePriority(days);

        List<Todo> pending = baseMapper.selectPendingByItemAndType(item.getId(), type.getCode());
        boolean currentDueExists = false;
        for (Todo existing : pending) {
            if (!dueDate.equals(existing.getDueDate())) {
                // 截止日变更时保留旧待办的历史和唯一键，换成与器材当前截止日一致的待办。
                baseMapper.update(null, pendingTodo(existing.getId())
                        .set(Todo::getStatus, Todo.STATUS_HANDLED)
                        .set(Todo::getHandledAt, LocalDateTime.now()));
                continue;
            }
            currentDueExists = true;
            if (!Objects.equals(existing.getAlertWindow(), alertWindow)
                    || !Objects.equals(existing.getPriority(), priority)) {
                // 超期时 alertWindow 要被清成 null；updateById 默认 NOT_NULL 策略
                // 会忽略 null 字段，必须用显式 set 的 UpdateWrapper 才能真正清空。
                LambdaUpdateWrapper<Todo> update = pendingTodo(existing.getId())
                        .set(Todo::getAlertWindow, alertWindow)
                        .set(Todo::getPriority, priority);
                baseMapper.update(null, update);
            }
        }
        if (currentDueExists) {
            return 0;
        }

        Todo todo = new Todo();
        todo.setItemId(item.getId());
        todo.setLocationAtCreation(item.getLocationId());
        todo.setTodoType(type.getCode());
        todo.setDueDate(dueDate);
        todo.setAlertWindow(alertWindow);
        todo.setPriority(priority);
        todo.setStatus(Todo.STATUS_PENDING);
        todo.setSource("SCHEDULED");

        // 冲突交给 SQL 的 ON CONFLICT 处理：在 PG 里捕获异常会让整个事务失效
        return baseMapper.insertIgnoreDuplicate(todo);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Todo handle(Long id, Long handledBy) {
        Todo todo = getById(id);
        if (todo == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "待办不存在");
        }
        var scope = BusinessDataScope.current();
        if (scope.restricted()) {
            EquipmentItem item = itemMapper.selectOne(new LambdaQueryWrapper<EquipmentItem>()
                    .eq(EquipmentItem::getId, todo.getItemId()).last("FOR UPDATE"));
            scope.requireLocation(item == null ? null : item.getLocationId());
        }
        if (todo.isHandled()) {
            throw new BusinessException("该待办已处理，无需重复操作");
        }
        if (TodoTypeEnum.INSPECTION.getCode().equals(todo.getTodoType())) {
            throw new BusinessException("请提交巡检记录以完成巡检待办");
        }

        LocalDateTime handledAt = LocalDateTime.now();
        int updated = baseMapper.update(null, pendingTodo(id)
                .set(Todo::getStatus, Todo.STATUS_HANDLED)
                .set(Todo::getHandledAt, handledAt)
                .set(Todo::getHandledBy, handledBy));
        if (updated != 1) {
            throw new BusinessException("该待办已处理，无需重复操作");
        }
        todo.setStatus(Todo.STATUS_HANDLED);
        todo.setHandledAt(handledAt);
        todo.setHandledBy(handledBy);
        return todo;
    }

    private LambdaUpdateWrapper<Todo> pendingTodo(Long id) {
        return new LambdaUpdateWrapper<Todo>()
                .eq(Todo::getId, id)
                .eq(Todo::getStatus, Todo.STATUS_PENDING);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int closePending(Long itemId, String todoType, Long handledBy) {
        LambdaUpdateWrapper<Todo> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(Todo::getItemId, itemId)
                .eq(Todo::getTodoType, todoType)
                .eq(Todo::getStatus, Todo.STATUS_PENDING)
                .set(Todo::getStatus, Todo.STATUS_HANDLED)
                .set(Todo::getHandledAt, LocalDateTime.now())
                .set(Todo::getHandledBy, handledBy);
        return baseMapper.update(null, wrapper);
    }
}

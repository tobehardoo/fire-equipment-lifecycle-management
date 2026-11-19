package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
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
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 待办服务实现。
 *
 * <p>扫描规则刻意保持窄：只看"到期"与"超龄"，不预测、不猜测。
 * 一条待办必须能回答"哪台器材、该做什么、什么时候该做完"。
 */
@Service
public class TodoServiceImpl extends ServiceImpl<TodoMapper, Todo> implements TodoService {

    private static final Logger log = LoggerFactory.getLogger(TodoServiceImpl.class);

    /** 预警视野：只提前 30 天生成待办，更远的未来不打扰人 */

    private final EquipmentItemMapper itemMapper;

    public TodoServiceImpl(EquipmentItemMapper itemMapper) {
        this.itemMapper = itemMapper;
    }

    @Override
    public PageResult<TodoView> pageTodos(long current, long size, Integer status, String todoType, Integer priority) {
        long pageSize = size > 0 ? size : 10;
        long pageNo = current > 0 ? current : 1;
        Page<TodoView> page = new Page<>(pageNo, pageSize);
        return PageResult.from(baseMapper.selectViewPage(page, status, todoType, priority));
    }

    @Override
    public long countPending() {
        LambdaQueryWrapper<Todo> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Todo::getStatus, Todo.STATUS_PENDING);
        return baseMapper.selectCount(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int scanAndGenerate() {
        LocalDate today = LocalDate.now();
        LocalDate horizon = today.plusDays(Todo.ALERT_WINDOW_DAYS);

        int created = 0;

        for (EquipmentItem item : itemMapper.selectInspectionDueBefore(horizon)) {
            created += upsert(item.getId(), TodoTypeEnum.INSPECTION, item.getNextInspectionAt(), today);
        }
        for (EquipmentItem item : itemMapper.selectMaintenanceDueBefore(horizon)) {
            created += upsert(item.getId(), TodoTypeEnum.MAINTENANCE, item.getNextMaintenanceAt(), today);
        }
        for (EquipmentItem item : itemMapper.selectBeyondServiceLife(today)) {
            created += upsert(item.getId(), TodoTypeEnum.SCRAP, item.getExpireAt(), today);
        }

        log.info("待办扫描完成：新增 {} 条，待处理合计 {} 条", created, countPending());
        return created;
    }

    /**
     * 幂等写入：同一器材同一类型只保留一条待处理待办。
     *
     * <p>重复扫描时只刷新档位与优先级——器材从"还有 20 天"走到"还有 3 天"，
     * 应当是那条待办变急，而不是多出一条新待办。
     */
    private int upsert(Long itemId, TodoTypeEnum type, LocalDate dueDate, LocalDate today) {
        if (dueDate == null) {
            return 0;
        }

        long days = ChronoUnit.DAYS.between(today, dueDate);
        Integer alertWindow = Todo.resolveAlertWindow(days);
        int priority = Todo.resolvePriority(days);

        List<Todo> pending = baseMapper.selectPendingByItemAndType(itemId, type.getCode());
        if (!pending.isEmpty()) {
            Todo existing = pending.get(0);
            if (!java.util.Objects.equals(existing.getAlertWindow(), alertWindow)
                    || !java.util.Objects.equals(existing.getPriority(), priority)) {
                // 超期时 alertWindow 要被清成 null；updateById 默认 NOT_NULL 策略
                // 会忽略 null 字段，必须用显式 set 的 UpdateWrapper 才能真正清空。
                LambdaUpdateWrapper<Todo> update = new LambdaUpdateWrapper<>();
                update.eq(Todo::getId, existing.getId())
                        .set(Todo::getAlertWindow, alertWindow)
                        .set(Todo::getPriority, priority);
                baseMapper.update(null, update);
            }
            return 0;
        }

        Todo todo = new Todo();
        todo.setItemId(itemId);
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
        if (todo.isHandled()) {
            throw new BusinessException("该待办已处理，无需重复操作");
        }

        todo.setStatus(Todo.STATUS_HANDLED);
        todo.setHandledAt(LocalDateTime.now());
        todo.setHandledBy(handledBy);
        baseMapper.updateById(todo);
        return todo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int closePending(Long itemId, String todoType) {
        LambdaUpdateWrapper<Todo> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(Todo::getItemId, itemId)
                .eq(Todo::getTodoType, todoType)
                .eq(Todo::getStatus, Todo.STATUS_PENDING)
                .set(Todo::getStatus, Todo.STATUS_HANDLED)
                .set(Todo::getHandledAt, LocalDateTime.now());
        return baseMapper.update(null, wrapper);
    }
}

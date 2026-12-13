package com.firesafety.service;

import java.util.List;
import com.firesafety.common.PageResult;
import com.baomidou.mybatisplus.extension.service.IService;
import com.firesafety.dto.TodoView;
import com.firesafety.entity.Todo;

/**
 * 待办服务接口。
 *
 * <p>待办是"主动巡检"的落点：系统定时扫描到期与超期器材，把结果写成待办等人处理。
 * 这里不做推送，理由见 docs/adr/0004。
 */
public interface TodoService extends IService<Todo> {

    /**
     * 分页查询待办，默认按优先级升序、到期日升序。
     *
     * @param current  当前页码
     * @param size     每页条数
     * @param status   状态（0-待处理，1-已处理），为 null 时不过滤
     * @param todoType 类型，为 null 时不过滤
     * @param priority 优先级，为 null 时不过滤
     * @param overdue  只查询截止日在今天之前的待处理项
     */
    PageResult<TodoView> pageTodos(long current, long size, Integer status, String todoType, Integer priority,
                                   boolean overdue);

    default PageResult<TodoView> pageTodos(long current, long size, Integer status, String todoType, Integer priority,
                                           boolean overdue, List<Long> scopedLocationIds) {
        return pageTodos(current, size, status, todoType, priority, overdue);
    }

    /**
     * 统计待处理数量，用于前端角标。
     */
    long countPending();

    default long countPending(String todoType, List<Long> scopedLocationIds) {
        return countPending();
    }

    /**
     * 扫描到期与超期器材并生成待办。
     *
     * <p>幂等：同一器材同一类型只保留一条待处理待办，重复扫描只会刷新档位与优先级，
     * 不会堆积重复项。
     *
     * @return 本次新增的待办数量
     */
    int scanAndGenerate();

    /**
     * 处理待办。只有待处理的待办可以被处理，重复处理抛出业务异常。
     */
    Todo handle(Long id, Long handledBy);

    /**
     * 由业务动作自动关闭待办。
     *
     * <p>与 {@link #handle} 的区别：这是"事情已经做完了，待办随之消失"，
     * 不是"人手工点掉了待办"。因此不校验处理人，也不因为已处理而报错。
     *
     * @param itemId   器材ID
     * @param todoType 待办类型
     * @param handledBy 触发业务动作的实际人员，可空
     * @return 被关闭的待办数量
     */
    int closePending(Long itemId, String todoType, Long handledBy);
}

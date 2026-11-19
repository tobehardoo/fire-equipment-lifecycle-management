package com.firesafety.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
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
     * @param page     分页参数
     * @param status   状态（0-待处理，1-已处理），为 null 时不过滤
     * @param todoType 类型，为 null 时不过滤
     * @param priority 优先级，为 null 时不过滤
     */
    Page<Todo> pageTodos(Page<Todo> page, Integer status, String todoType, Integer priority);

    /**
     * 统计待处理数量，用于前端角标。
     */
    long countPending();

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
}

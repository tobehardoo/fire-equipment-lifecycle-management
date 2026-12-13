package com.firesafety.service;

import java.util.List;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.entity.InspectionRecord;

/**
 * 巡检服务接口。
 *
 * <p>巡检是整个闭环的收口动作：提交一条记录，同时推进器材的检验日期、
 * 关闭对应待办、留下履历。三件事必须一起成功，否则台账会和实际脱节。
 */
public interface InspectionService extends IService<InspectionRecord> {

    /**
     * 分页查询巡检记录。
     *
     * @param page   分页参数
     * @param itemId 器材ID（可选）
     * @param result 结果（可选）
     */
    Page<InspectionRecord> pageRecords(Page<InspectionRecord> page, Long itemId, Integer result, Long todoId);

    default Page<InspectionRecord> pageRecords(Page<InspectionRecord> page, Long itemId, Integer result,
                                               Long todoId, List<Long> scopedLocationIds) {
        return pageRecords(page, itemId, result, todoId);
    }

    InspectionRecord getRecord(Long id);

    /**
     * 提交巡检。
     *
     * <p>正常：顺延下次检验日期，关闭检验待办，写入 INSPECTED 履历。
     * 异常：器材转入待报废（真正报废仍需人工审批），同样关闭待办并留痕。
     *
     * @return 写入的巡检记录
     */
    InspectionRecord submit(InspectionRequest request);
}

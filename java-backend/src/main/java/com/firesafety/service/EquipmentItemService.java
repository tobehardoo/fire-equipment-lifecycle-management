package com.firesafety.service;

import java.util.List;
import com.baomidou.mybatisplus.extension.service.IService;
import com.firesafety.common.PageResult;
import com.firesafety.dto.EquipmentDetail;
import com.firesafety.dto.EquipmentItemView;
import com.firesafety.dto.MaintenanceFinishRequest;
import com.firesafety.entity.EquipmentItem;

/**
 * 器材个体服务接口。
 *
 * <p>所有会改变器材事实的动作都从这里走，并在同一个事务内写一条履历事件。
 * 状态合法性由 {@code EquipmentStatusEnum.allowedTargets()} 定义，
 * 本接口不重复实现跃迁规则，只负责校验与落库。
 */
public interface EquipmentItemService extends IService<EquipmentItem> {

    /**
     * 查询器材台账：器材 + 型号名 + 点位名 + 风险等级 + 剩余天数。
     *
     * <p>风险由 {@code ComplianceRisk} 判定并用于筛选与排序，是唯一实现；
     * 因此返回 {@code PageResult} 而不是 MyBatis 的 {@code Page}。
     *
     * @param current    当前页码，从 1 开始
     * @param size       每页大小
     * @param keyword    器材编号或序列号关键字（可选）
     * @param modelId    型号ID（可选）
     * @param locationId 点位ID（可选）
     * @param status     生命周期阶段（可选）
     * @param riskLevel  合规风险编码 ok/soon/over/aged/noloc（可选）
     */
    PageResult<EquipmentItemView> pageItems(long current, long size, String keyword,
                                            Long modelId, Long locationId, Integer status,
                                            String riskLevel);

    PageResult<EquipmentItemView> pageItems(long current, long size, String keyword,
                                            Long modelId, Long locationId, Integer status,
                                            String riskLevel, Integer dueWindow,
                                            Boolean includeUnassigned, List<Long> scopedLocationIds);

    /**
     * 查询器材详情，含型号、点位与完整履历。
     */
    EquipmentDetail getDetail(Long id);

    /**
     * 聚合可用台数。
     *
     * <p>这是 ADR 0003 的落地形态：不存在数量字段，可用台数永远现算。
     *
     * @param modelId    型号ID
     * @param locationId 点位ID，为 null 时不限点位
     */
    long countAvailable(Long modelId, Long locationId);

    /**
     * 入库：待入库 → 在库。
     *
     * <p>器材由采购收货生成时处于"待入库"，验收合格后才进入在库，
     * 这一步之后才可以被启用并绑定点位。
     */
    EquipmentItem inbound(Long id);

    /**
     * 启用：在库 → 在用，绑定点位并按型号周期推导下次检验与维保日期。
     */
    EquipmentItem enable(Long id, Long locationId);

    /**
     * 调拨：变更点位但不改变阶段。
     */
    EquipmentItem transfer(Long id, Long locationId);

    /**
     * 送维保：在用 → 维保中。
     */
    EquipmentItem startMaintenance(Long id, String reason);

    /**
     * 维保完成：维保中 → 在用，写入维保记录并顺延维保日期。
     *
     * @param request 维保明细，可为 null（表示只登记完成，不记录类型与费用）
     */
    EquipmentItem finishMaintenance(Long id, MaintenanceFinishRequest request);

    /**
     * 巡检通过：顺延下次检验日期。
     *
     * <p>巡检不改变阶段，因此这里不做跃迁，只推进日期。履历由调用方写入——
     * 一次巡检只应产生一条 INSPECTED 事件，放在这里会和异常分支重复。
     *
     * @param id 器材ID
     */
    EquipmentItem completeInspection(Long id);

    /** 下列动作由整改服务在持有器材行锁的同一事务中调用。 */
    void holdForInspectionRemediation(EquipmentItem item);

    void startRemediationMaintenance(EquipmentItem item, String reason);

    void finishRemediationMaintenance(EquipmentItem item, MaintenanceFinishRequest request);

    void releaseAfterReinspection(EquipmentItem item);

    void referRemediationToScrap(EquipmentItem item, String reason, Long operatorId);

    /**
     * 标记待报废：在库/在用/维保中 → 待报废。
     */
    EquipmentItem markPendingScrap(Long id, String reason);

    /** 巡检记录触发报批报废时，记录对应待办的处理人。 */
    EquipmentItem markPendingScrap(Long id, String reason, Long operatorId);

    /**
     * 报废：待报废 → 已报废，不可逆。
     */
    EquipmentItem scrap(Long id, String reason);
}

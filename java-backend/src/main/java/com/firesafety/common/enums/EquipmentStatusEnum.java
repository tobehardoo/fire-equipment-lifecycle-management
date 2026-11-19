package com.firesafety.common.enums;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * 器材生命周期阶段枚举。
 *
 * <p>六态是封闭集合，新增阶段必须同时修改 {@link #allowedTargets()}，
 * 否则任何跃迁都会被 {@link #canTransitionTo(EquipmentStatusEnum)} 拒绝。
 *
 * <p>阶段语义见根目录 CONTEXT.md，不可逆操作的审批约束见
 * docs/adr/0005-irreversible-actions-always-require-approval.md。
 */
public enum EquipmentStatusEnum {

    /** 待入库：采购单已生成器材编号，尚未完成验收入库 */
    PENDING_INBOUND(10, "待入库"),

    /** 在库：已入库，尚未绑定点位 */
    IN_STOCK(20, "在库"),

    /** 在用：已启用并绑定点位，计入可用台数 */
    IN_USE(30, "在用"),

    /** 维保中：正在充装、换件或试压，不计入可用台数 */
    UNDER_MAINTENANCE(40, "维保中"),

    /** 待报废：已判定不再适用，等待人工审批 */
    PENDING_SCRAP(50, "待报废"),

    /** 已报废：终态，不可撤销 */
    SCRAPPED(60, "已报废");

    private final Integer code;
    private final String description;

    EquipmentStatusEnum(Integer code, String description) {
        this.code = code;
        this.description = description;
    }

    public Integer getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }

    /**
     * 返回当前阶段允许跃迁到的目标阶段集合。
     *
     * <p>刻意不提供"从在库回到待入库"或"从在用回到在库"的路径：
     * 器材离开点位应当用调拨表达，而不是回退阶段。
     */
    public Set<EquipmentStatusEnum> allowedTargets() {
        switch (this) {
            case PENDING_INBOUND:
                return EnumSet.of(IN_STOCK);
            case IN_STOCK:
                // 新购器材验收不合格可直接进入待报废，无需先启用
                return EnumSet.of(IN_USE, PENDING_SCRAP);
            case IN_USE:
                return EnumSet.of(UNDER_MAINTENANCE, PENDING_SCRAP);
            case UNDER_MAINTENANCE:
                return EnumSet.of(IN_USE, PENDING_SCRAP);
            case PENDING_SCRAP:
                // 复检合格可回到在用，需返修则进入维保中
                return EnumSet.of(IN_USE, UNDER_MAINTENANCE, SCRAPPED);
            case SCRAPPED:
            default:
                return Collections.emptySet();
        }
    }

    /**
     * 判断从当前阶段到目标阶段的跃迁是否合法。
     *
     * <p>同阶段跃迁返回 false：状态未变化不应产生履历事件。
     */
    public boolean canTransitionTo(EquipmentStatusEnum target) {
        if (target == null) {
            return false;
        }
        return allowedTargets().contains(target);
    }

    /**
     * 是否为终态。终态器材不再产生任何待办。
     */
    public boolean isTerminal() {
        return this == SCRAPPED;
    }

    /**
     * 是否计入"可用台数"。仅"在用"器材计入，其余一律不计。
     *
     * <p>可用台数不是被维护的字段，而是按 型号 + 本阶段 聚合的结果，见 CONTEXT.md。
     */
    public boolean isCountable() {
        return this == IN_USE;
    }

    /**
     * 是否需要绑定点位。在用与待报废器材必须有归属点位。
     */
    public boolean requiresLocation() {
        return this == IN_USE || this == PENDING_SCRAP;
    }

    public static EquipmentStatusEnum getByCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (EquipmentStatusEnum status : values()) {
            if (status.getCode().equals(code)) {
                return status;
            }
        }
        return null;
    }

    public static boolean isValid(Integer code) {
        return getByCode(code) != null;
    }
}

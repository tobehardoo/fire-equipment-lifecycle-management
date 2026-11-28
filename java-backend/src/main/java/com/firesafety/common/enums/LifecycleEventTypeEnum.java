package com.firesafety.common.enums;

/**
 * 器材履历事件类型。
 *
 * <p>履历是只追加的：任何状态变更或位置变更都必须留下一条事件，
 * 因此事件类型必须覆盖所有会改变器材事实的动作。
 */
public enum LifecycleEventTypeEnum {

    /** 实体化：入库时为每台器材生成编号 */
    CREATED("CREATED", "生成器材"),

    /** 入库完成 */
    INBOUND("INBOUND", "入库"),

    /** 启用：绑定点位，开始承担检验义务 */
    ENABLED("ENABLED", "启用"),

    /** 调拨：变更点位，不改编号与履历 */
    TRANSFERRED("TRANSFERRED", "调拨"),

    /** 送维保 */
    MAINTENANCE_STARTED("MAINTENANCE_STARTED", "送维保"),

    /** 维保完成 */
    MAINTAINED("MAINTAINED", "维保完成"),

    /** 巡检：不改变阶段，但会顺延下次检验日期 */
    INSPECTED("INSPECTED", "巡检"),

    REMEDIATION_REPORTED("REMEDIATION_REPORTED", "发现巡检异常"),
    REMEDIATION_ASSIGNED("REMEDIATION_ASSIGNED", "指派整改"),
    REMEDIATION_RECTIFIED("REMEDIATION_RECTIFIED", "提交整改"),
    REMEDIATION_REVIEWED("REMEDIATION_REVIEWED", "复验整改"),
    REMEDIATION_REFERRED("REMEDIATION_REFERRED", "转入报废流程"),

    /** 标记待报废 */
    PENDING_SCRAP("PENDING_SCRAP", "标记待报废"),

    /** 报废：终态，不可逆 */
    SCRAPPED("SCRAPPED", "报废");

    private final String code;
    private final String label;

    LifecycleEventTypeEnum(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public static LifecycleEventTypeEnum getByCode(String code) {
        if (code == null) {
            return null;
        }
        for (LifecycleEventTypeEnum type : values()) {
            if (type.code.equals(code)) {
                return type;
            }
        }
        return null;
    }
}

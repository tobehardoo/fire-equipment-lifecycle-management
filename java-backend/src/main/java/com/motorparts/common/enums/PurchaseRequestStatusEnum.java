package com.motorparts.common.enums;

/**
 * 采购申请状态枚举。
 *
 * <p>申请是意图表达，尚未承诺金额；批准后才允许转采购单。
 */
public enum PurchaseRequestStatusEnum {

    /** 待审批 */
    PENDING(10, "待审批"),

    /** 已批准，可转采购单 */
    APPROVED(20, "已批准"),

    /** 已驳回，不可直接重新提交，需新建申请 */
    REJECTED(30, "已驳回"),

    /** 已转采购单 */
    CONVERTED(40, "已转采购单");

    private final Integer code;
    private final String description;

    PurchaseRequestStatusEnum(Integer code, String description) {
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
     * 判断当前状态能否转为目标状态。
     */
    public boolean canTransitionTo(PurchaseRequestStatusEnum target) {
        if (target == null) {
            return false;
        }
        switch (this) {
            case PENDING:
                return target == APPROVED || target == REJECTED;
            case APPROVED:
                return target == CONVERTED;
            case REJECTED:
            case CONVERTED:
            default:
                return false;
        }
    }

    public static PurchaseRequestStatusEnum getByCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (PurchaseRequestStatusEnum status : values()) {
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

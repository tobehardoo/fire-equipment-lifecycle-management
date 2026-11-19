package com.firesafety.common.enums;

/**
 * 采购单状态。
 *
 * <p>编号沿用库里约定的 10/20/30/40/50，与采购申请（10~40）区分开，
 * 避免两套状态混用同一个枚举。
 */
public enum PurchaseOrderStatusEnum {

    /** 待审核 */
    PENDING_REVIEW(10, "待审核"),

    /** 已审核 */
    REVIEWED(20, "已审核"),

    /** 采购中，等待收货 */
    PURCHASING(30, "采购中"),

    /** 已入库：全部行都已实体化为器材 */
    RECEIVED(40, "已入库"),

    /** 已取消 */
    CANCELLED(50, "已取消");

    private final Integer code;
    private final String description;

    PurchaseOrderStatusEnum(Integer code, String description) {
        this.code = code;
        this.description = description;
    }

    public Integer getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }

    public static PurchaseOrderStatusEnum getByCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (PurchaseOrderStatusEnum status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }
}

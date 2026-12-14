package com.firesafety.dto;

/**
 * 采购申请创建请求。
 */
public class PurchaseRequestCreateRequest {

    /**
     * 型号ID
     */
    private Long modelId;

    /**
     * 申请数量
     */
    private Integer quantity;

    /**
     * 事由（1-补库，2-新增点位，3-报废替换）
     */
    private Integer reason;

    /**
     * 目标点位ID
     */
    private Long targetLocationId;

    /**
     * 申请人ID
     */
    private Long applicantId;

    /**
     * 备注
     */
    private String remark;

    /**
     * 来源（MANUAL / AGENT）
     */
    private String source;

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long modelId) {
        this.modelId = modelId;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public Integer getReason() {
        return reason;
    }

    public void setReason(Integer reason) {
        this.reason = reason;
    }

    public Long getTargetLocationId() {
        return targetLocationId;
    }

    public void setTargetLocationId(Long targetLocationId) {
        this.targetLocationId = targetLocationId;
    }

    public Long getApplicantId() {
        return applicantId;
    }

    public void setApplicantId(Long applicantId) {
        this.applicantId = applicantId;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }
}

package com.firesafety.dto;

import com.firesafety.entity.PurchaseRequest;

/**
 * 采购申请列表行：申请本身 + 型号名 + 申请人名 + 目标点位名。
 *
 * <p>继承实体是为了让响应体保持超集——申请单里 {@code modelId} 这类外键
 * 仍按原样返回，而审批界面需要的是"审批人一眼能看懂"的名称。
 */
public class PurchaseRequestView extends PurchaseRequest {

    /** 型号名称，来自 equipment_model.name。 */
    private String modelName;

    /** 申请人姓名，来自 app_user.real_name；未建档时退回 username。 */
    private String applicantName;

    /** 目标点位名称，未指定目标点位时为 null。 */
    private String locationName;

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public String getApplicantName() {
        return applicantName;
    }

    public void setApplicantName(String applicantName) {
        this.applicantName = applicantName;
    }

    public String getLocationName() {
        return locationName;
    }

    public void setLocationName(String locationName) {
        this.locationName = locationName;
    }
}

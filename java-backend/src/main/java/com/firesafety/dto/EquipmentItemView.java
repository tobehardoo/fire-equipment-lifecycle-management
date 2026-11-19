package com.firesafety.dto;

import com.firesafety.entity.EquipmentItem;

/**
 * 器材台账行：器材个体 + 型号名 + 点位名 + 风险判定结果。
 *
 * <p>继承实体而不是另起一份字段清单，是为了让响应体成为实体的<b>超集</b>：
 * MCP 工具与旧调用方按原有字段读取，不会因为换视图而拿到 null。
 * 另外四个字段都是派生的，不落库。
 */
public class EquipmentItemView extends EquipmentItem {

    /** 型号名称，来自 equipment_model.name。 */
    private String modelName;

    /** 点位名称，来自 placement_location.name；未绑定点位时为 null。 */
    private String locationName;

    /** 合规风险编码：ok / soon / over / aged / noloc，判定见 ComplianceRisk。 */
    private String riskLevel;

    /** 距最近一次应做处置的剩余天数，负数表示已超期，无应做处置时为 null。 */
    private Long daysToDue;

    /**
     * 当前阶段允许执行的意图动作，取自状态机的 allowedTargets()。
     *
     * <p>由后端算出而不是前端按状态写死，否则"页面给了按钮、后端拒绝"会反复出现。
     * 取值：enable / transfer / startMaintenance / finishMaintenance / pendingScrap / scrap。
     */
    private java.util.List<String> allowedActions;

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public String getLocationName() {
        return locationName;
    }

    public void setLocationName(String locationName) {
        this.locationName = locationName;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public Long getDaysToDue() {
        return daysToDue;
    }

    public void setDaysToDue(Long daysToDue) {
        this.daysToDue = daysToDue;
    }

    public java.util.List<String> getAllowedActions() {
        return allowedActions;
    }

    public void setAllowedActions(java.util.List<String> allowedActions) {
        this.allowedActions = allowedActions;
    }
}

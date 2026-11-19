package com.firesafety.dto;

import java.math.BigDecimal;

/**
 * 维保完成请求。
 *
 * <p>字段可空：现场可能只登记"修好了"，事后才补费用与报告。
 * 但类型与执行方一起填才构成一条有意义的维保记录。
 */
public class MaintenanceFinishRequest {

    /**
     * 维保类型（1-充装，2-换件，3-试压，4-其他）
     */
    private Integer maintenanceType;

    /**
     * 执行方
     */
    private String vendor;

    /**
     * 费用
     */
    private BigDecimal cost;

    /**
     * 报告文件路径
     */
    private String reportPath;

    /**
     * 操作人ID
     */
    private Long operatorId;

    public Integer getMaintenanceType() {
        return maintenanceType;
    }

    public void setMaintenanceType(Integer maintenanceType) {
        this.maintenanceType = maintenanceType;
    }

    public String getVendor() {
        return vendor;
    }

    public void setVendor(String vendor) {
        this.vendor = vendor;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public void setCost(BigDecimal cost) {
        this.cost = cost;
    }

    public String getReportPath() {
        return reportPath;
    }

    public void setReportPath(String reportPath) {
        this.reportPath = reportPath;
    }

    public Long getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(Long operatorId) {
        this.operatorId = operatorId;
    }
}

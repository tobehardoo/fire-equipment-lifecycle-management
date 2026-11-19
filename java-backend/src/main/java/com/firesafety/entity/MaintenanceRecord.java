package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 维保记录。
 *
 * <p>维保是修复性处置（充装、换件、试压），与巡检的区别在于它会让器材离开"在用"：
 * 维保期间器材不可用，也不计入可用台数。
 */
@TableName("maintenance_record")
public class MaintenanceRecord extends BaseEntity {

    /** 充装 */
    public static final int TYPE_REFILL = 1;

    /** 换件 */
    public static final int TYPE_REPLACE = 2;

    /** 试压 */
    public static final int TYPE_PRESSURE_TEST = 3;

    /** 其他 */
    public static final int TYPE_OTHER = 4;

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 器材ID
     */
    @TableField("item_id")
    private Long itemId;

    /**
     * 类型（1-充装，2-换件，3-试压，4-其他）
     */
    @TableField("maintenance_type")
    private Integer maintenanceType;

    /**
     * 维保时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("performed_at")
    private LocalDateTime performedAt;

    /**
     * 执行方
     */
    private String vendor;

    /**
     * 费用
     */
    private BigDecimal cost;

    /**
     * 本次维保推导的下次到期日
     */
    @JsonFormat(pattern = "yyyy-MM-dd")
    @TableField("next_due_at")
    private LocalDate nextDueAt;

    /**
     * 报告文件路径
     */
    @TableField("report_path")
    private String reportPath;

    /**
     * 录入人ID
     */
    @TableField("operator_id")
    private Long operatorId;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getItemId() {
        return itemId;
    }

    public void setItemId(Long itemId) {
        this.itemId = itemId;
    }

    public Integer getMaintenanceType() {
        return maintenanceType;
    }

    public void setMaintenanceType(Integer maintenanceType) {
        this.maintenanceType = maintenanceType;
    }

    public LocalDateTime getPerformedAt() {
        return performedAt;
    }

    public void setPerformedAt(LocalDateTime performedAt) {
        this.performedAt = performedAt;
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

    public LocalDate getNextDueAt() {
        return nextDueAt;
    }

    public void setNextDueAt(LocalDate nextDueAt) {
        this.nextDueAt = nextDueAt;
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

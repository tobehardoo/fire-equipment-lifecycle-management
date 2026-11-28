package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.firesafety.common.enums.EquipmentStatusEnum;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 器材个体实体类。
 *
 * <p>一台器材一行，{@code equipmentNo} 唯一且终身不变。系统的"可用台数"
 * 由型号、阶段及巡检停用状态聚合得出，不存在单独的数量字段，
 * 见 docs/adr/0003-equipment-item-replaces-quantity-inventory.md。
 *
 * <p>{@code version} 用于乐观锁：两台终端同时报废同一台器材时，
 * 只有一次更新能成功。
 */
@TableName("equipment_item")
public class EquipmentItem extends BaseEntity {

    /**
     * 器材ID
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 器材编号，唯一且终身不变
     */
    @TableField("equipment_no")
    private String equipmentNo;

    /**
     * 型号ID
     */
    @TableField("model_id")
    private Long modelId;

    /**
     * 出厂序列号
     */
    @TableField("serial_no")
    private String serialNo;

    /**
     * 生命周期阶段，取值见 EquipmentStatusEnum
     */
    private Integer status;

    /** 存在未闭合的巡检异常整改，器材暂不计入可用台数。 */
    @TableField("inspection_hold")
    private Boolean inspectionHold;

    /**
     * 当前点位ID，仅在用与待报废时非空
     */
    @TableField("location_id")
    private Long locationId;

    /**
     * 来源供应商ID
     */
    @TableField("supplier_id")
    private Long supplierId;

    /**
     * 来源采购单ID
     */
    @TableField("purchase_order_id")
    private Long purchaseOrderId;

    /**
     * 出厂日期
     */
    @JsonFormat(pattern = "yyyy-MM-dd")
    @TableField("produced_at")
    private LocalDate producedAt;

    /**
     * 启用时间，履历起点
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("enabled_at")
    private LocalDateTime enabledAt;

    /**
     * 报废期限，按型号使用年限推算
     */
    @JsonFormat(pattern = "yyyy-MM-dd")
    @TableField("expire_at")
    private LocalDate expireAt;

    /**
     * 下次检验日期
     */
    @JsonFormat(pattern = "yyyy-MM-dd")
    @TableField("next_inspection_at")
    private LocalDate nextInspectionAt;

    /**
     * 下次维保日期
     */
    @JsonFormat(pattern = "yyyy-MM-dd")
    @TableField("next_maintenance_at")
    private LocalDate nextMaintenanceAt;

    /**
     * 最近检验时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("last_inspection_at")
    private LocalDateTime lastInspectionAt;

    /**
     * 最近维保时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("last_maintenance_at")
    private LocalDateTime lastMaintenanceAt;

    /**
     * 乐观锁版本号
     */
    @Version
    private Integer version;

    /**
     * 备注
     */
    private String remark;

    /**
     * 当前阶段枚举，非法编码返回 null。
     */
    public EquipmentStatusEnum currentStatus() {
        return EquipmentStatusEnum.getByCode(status);
    }

    /**
     * 判断能否跃迁到目标阶段。
     */
    public boolean canTransitionTo(EquipmentStatusEnum target) {
        EquipmentStatusEnum current = currentStatus();
        return current != null && current.canTransitionTo(target);
    }

    /**
     * 距下次检验剩余天数。免检或未设置返回 null。
     */
    public Long daysToInspection(LocalDate today) {
        if (nextInspectionAt == null) {
            return null;
        }
        return ChronoUnit.DAYS.between(today, nextInspectionAt);
    }

    /**
     * 是否已超期未检验。
     *
     * <p>超期是合规事件，"今天到期"不算超期，因此使用严格小于。
     */
    public boolean isInspectionOverdue(LocalDate today) {
        return nextInspectionAt != null && nextInspectionAt.isBefore(today);
    }

    /**
     * 是否已超过报废期限。
     */
    public boolean isBeyondServiceLife(LocalDate today) {
        return expireAt != null && expireAt.isBefore(today);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getEquipmentNo() {
        return equipmentNo;
    }

    public void setEquipmentNo(String equipmentNo) {
        this.equipmentNo = equipmentNo;
    }

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long modelId) {
        this.modelId = modelId;
    }

    public String getSerialNo() {
        return serialNo;
    }

    public void setSerialNo(String serialNo) {
        this.serialNo = serialNo;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public boolean hasInspectionHold() {
        return Boolean.TRUE.equals(inspectionHold);
    }

    public Boolean getInspectionHold() {
        return inspectionHold;
    }

    public void setInspectionHold(Boolean inspectionHold) {
        this.inspectionHold = inspectionHold;
    }

    public Long getLocationId() {
        return locationId;
    }

    public void setLocationId(Long locationId) {
        this.locationId = locationId;
    }

    public Long getSupplierId() {
        return supplierId;
    }

    public void setSupplierId(Long supplierId) {
        this.supplierId = supplierId;
    }

    public Long getPurchaseOrderId() {
        return purchaseOrderId;
    }

    public void setPurchaseOrderId(Long purchaseOrderId) {
        this.purchaseOrderId = purchaseOrderId;
    }

    public LocalDate getProducedAt() {
        return producedAt;
    }

    public void setProducedAt(LocalDate producedAt) {
        this.producedAt = producedAt;
    }

    public LocalDateTime getEnabledAt() {
        return enabledAt;
    }

    public void setEnabledAt(LocalDateTime enabledAt) {
        this.enabledAt = enabledAt;
    }

    public LocalDate getExpireAt() {
        return expireAt;
    }

    public void setExpireAt(LocalDate expireAt) {
        this.expireAt = expireAt;
    }

    public LocalDate getNextInspectionAt() {
        return nextInspectionAt;
    }

    public void setNextInspectionAt(LocalDate nextInspectionAt) {
        this.nextInspectionAt = nextInspectionAt;
    }

    public LocalDate getNextMaintenanceAt() {
        return nextMaintenanceAt;
    }

    public void setNextMaintenanceAt(LocalDate nextMaintenanceAt) {
        this.nextMaintenanceAt = nextMaintenanceAt;
    }

    public LocalDateTime getLastInspectionAt() {
        return lastInspectionAt;
    }

    public void setLastInspectionAt(LocalDateTime lastInspectionAt) {
        this.lastInspectionAt = lastInspectionAt;
    }

    public LocalDateTime getLastMaintenanceAt() {
        return lastMaintenanceAt;
    }

    public void setLastMaintenanceAt(LocalDateTime lastMaintenanceAt) {
        this.lastMaintenanceAt = lastMaintenanceAt;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        EquipmentItem that = (EquipmentItem) o;
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}

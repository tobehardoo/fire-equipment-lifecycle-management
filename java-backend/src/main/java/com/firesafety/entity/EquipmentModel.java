package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;

/**
 * 器材型号实体类。
 *
 * <p>型号是检验与使用年限的规则载体：周期配在型号上，而不是逐台配置。
 * 一台器材的 {@code nextInspectionAt} 永远由所属型号的周期推导得出。
 */
@TableName("equipment_model")
public class EquipmentModel extends BaseEntity {

    /**
     * 型号ID
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 型号编码
     */
    @TableField("model_code")
    private String modelCode;

    /**
     * 型号名称，如 手提式干粉灭火器 MFZ/ABC4
     */
    private String name;

    /**
     * 器材类别，取值见 EquipmentCategoryEnum
     */
    private String category;

    /**
     * 规格参数
     */
    private String specification;

    /**
     * 计量单位
     */
    private String unit;

    /**
     * 参考采购单价
     */
    @TableField("purchase_price")
    private BigDecimal purchasePrice;

    /**
     * 常用供应商ID
     */
    @TableField("supplier_id")
    private Long supplierId;

    /**
     * 检验周期（天），0 表示免检
     */
    @TableField("inspection_cycle_days")
    private Integer inspectionCycleDays;

    /**
     * 维保周期（天），null 表示无需定期维保
     */
    @TableField("maintenance_cycle_days")
    private Integer maintenanceCycleDays;

    /**
     * 使用年限，超龄须报废
     */
    @TableField("service_life_years")
    private Integer serviceLifeYears;

    /**
     * 是否需试压（0-否，1-是）
     */
    @TableField("requires_pressure_test")
    private Integer requiresPressureTest;

    /**
     * 说明与适用标准
     */
    private String description;

    /**
     * 是否免检。周期为 0 或空表示无需检验。
     */
    public boolean isInspectionExempt() {
        return inspectionCycleDays == null || inspectionCycleDays <= 0;
    }

    /**
     * 是否需定期维保。
     */
    public boolean requiresMaintenance() {
        return maintenanceCycleDays != null && maintenanceCycleDays > 0;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getModelCode() {
        return modelCode;
    }

    public void setModelCode(String modelCode) {
        this.modelCode = modelCode;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getSpecification() {
        return specification;
    }

    public void setSpecification(String specification) {
        this.specification = specification;
    }

    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = unit;
    }

    public BigDecimal getPurchasePrice() {
        return purchasePrice;
    }

    public void setPurchasePrice(BigDecimal purchasePrice) {
        this.purchasePrice = purchasePrice;
    }

    public Long getSupplierId() {
        return supplierId;
    }

    public void setSupplierId(Long supplierId) {
        this.supplierId = supplierId;
    }

    public Integer getInspectionCycleDays() {
        return inspectionCycleDays;
    }

    public void setInspectionCycleDays(Integer inspectionCycleDays) {
        this.inspectionCycleDays = inspectionCycleDays;
    }

    public Integer getMaintenanceCycleDays() {
        return maintenanceCycleDays;
    }

    public void setMaintenanceCycleDays(Integer maintenanceCycleDays) {
        this.maintenanceCycleDays = maintenanceCycleDays;
    }

    public Integer getServiceLifeYears() {
        return serviceLifeYears;
    }

    public void setServiceLifeYears(Integer serviceLifeYears) {
        this.serviceLifeYears = serviceLifeYears;
    }

    public Integer getRequiresPressureTest() {
        return requiresPressureTest;
    }

    public void setRequiresPressureTest(Integer requiresPressureTest) {
        this.requiresPressureTest = requiresPressureTest;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        EquipmentModel that = (EquipmentModel) o;
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}

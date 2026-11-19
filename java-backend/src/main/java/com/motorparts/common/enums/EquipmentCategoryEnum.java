package com.motorparts.common.enums;

/**
 * 消防器材类别枚举。
 *
 * <p>类别决定默认的检验周期与使用年限，型号创建时可覆盖默认值。
 */
public enum EquipmentCategoryEnum {

    /** 灭火器：手提式、推车式，需年度检验与定期充装 */
    FIRE_EXTINGUISHER("灭火器", 365, 10),

    /** 消火栓：室内外消火栓、水泵接合器 */
    HYDRANT("消火栓", 365, 15),

    /** 火灾探测：烟感、温感、手动报警按钮 */
    FIRE_DETECTOR("火灾探测", 180, 12),

    /** 应急照明：应急灯、疏散指示标志 */
    EMERGENCY_LIGHT("应急照明", 180, 5),

    /** 防火门：常闭防火门及其闭门器 */
    FIRE_DOOR("防火门", 180, 10),

    /** 防烟面罩：过滤式自救呼吸器，一次性使用，按有效期管理 */
    SMOKE_MASK("防烟面罩", 1095, 3);

    private final String label;
    private final int defaultInspectionCycleDays;
    private final int defaultServiceLifeYears;

    EquipmentCategoryEnum(String label, int defaultInspectionCycleDays, int defaultServiceLifeYears) {
        this.label = label;
        this.defaultInspectionCycleDays = defaultInspectionCycleDays;
        this.defaultServiceLifeYears = defaultServiceLifeYears;
    }

    public String getLabel() {
        return label;
    }

    public int getDefaultInspectionCycleDays() {
        return defaultInspectionCycleDays;
    }

    public int getDefaultServiceLifeYears() {
        return defaultServiceLifeYears;
    }

    public static EquipmentCategoryEnum getByLabel(String label) {
        if (label == null) {
            return null;
        }
        for (EquipmentCategoryEnum category : values()) {
            if (category.getLabel().equals(label) || category.name().equals(label)) {
                return category;
            }
        }
        return null;
    }
}

package com.firesafety.dto;

import com.firesafety.entity.Todo;

/**
 * 待办列表行：待办本身 + 器材编号 + 型号名 + 点位名。
 *
 * <p>待办只存 {@code itemId}，而使用者看的是"哪台器材该做什么"——
 * 把编号与名称带出来，避免前端为每一行再查一次器材。
 */
public class TodoView extends Todo {

    /** 器材编号，如 FE-2026-0007。 */
    private String equipmentNo;

    /** 器材型号名。 */
    private String modelName;

    /** 器材当前点位名；未绑定点位时为 null。 */
    private String locationName;

    /** 器材当前点位 ID，用于按待办所在点位显示可执行操作。 */
    private Long locationId;

    public String getEquipmentNo() {
        return equipmentNo;
    }

    public void setEquipmentNo(String equipmentNo) {
        this.equipmentNo = equipmentNo;
    }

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

    public Long getLocationId() {
        return locationId;
    }

    public void setLocationId(Long locationId) {
        this.locationId = locationId;
    }
}

package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 点位实体类：器材部署的物理位置。
 *
 * <p>点位不是仓库库位。库位描述"东西放在哪一格"，点位描述"这台器材保护哪片区域"，
 * 因此点位带责任人，并且可以声明该点位应配哪些类别的器材。
 */
@TableName("placement_location")
public class PlacementLocation extends BaseEntity {

    /**
     * 点位ID
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 点位编码，如 A-3F-东
     */
    @TableField("location_code")
    private String locationCode;

    /**
     * 点位名称
     */
    private String name;

    /**
     * 所属区域ID
     */
    @TableField("region_id")
    private Long regionId;

    /**
     * 所属楼栋ID
     */
    @TableField("building_id")
    private Long buildingId;

    /**
     * 楼栋
     */
    private String building;

    /**
     * 楼层
     */
    private String floor;

    /**
     * 区域
     */
    private String area;

    /**
     * 该点位应配器材类别，逗号分隔，用于配置缺失判定
     */
    @TableField("category_required")
    private String categoryRequired;

    /**
     * 点位责任人ID
     */
    @TableField("responsible_user_id")
    private Long responsibleUserId;

    /**
     * 说明
     */
    private String description;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getLocationCode() {
        return locationCode;
    }

    public void setLocationCode(String locationCode) {
        this.locationCode = locationCode;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Long getRegionId() {
        return regionId;
    }

    public void setRegionId(Long regionId) {
        this.regionId = regionId;
    }

    public Long getBuildingId() {
        return buildingId;
    }

    public void setBuildingId(Long buildingId) {
        this.buildingId = buildingId;
    }

    public String getBuilding() {
        return building;
    }

    public void setBuilding(String building) {
        this.building = building;
    }

    public String getFloor() {
        return floor;
    }

    public void setFloor(String floor) {
        this.floor = floor;
    }

    public String getArea() {
        return area;
    }

    public void setArea(String area) {
        this.area = area;
    }

    public String getCategoryRequired() {
        return categoryRequired;
    }

    public void setCategoryRequired(String categoryRequired) {
        this.categoryRequired = categoryRequired;
    }

    public Long getResponsibleUserId() {
        return responsibleUserId;
    }

    public void setResponsibleUserId(Long responsibleUserId) {
        this.responsibleUserId = responsibleUserId;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    /**
     * 完整位置描述，用于 Agent 回复与报告中的可读定位。
     */
    public String fullAddress() {
        StringBuilder sb = new StringBuilder();
        if (building != null && !building.isEmpty()) {
            sb.append(building);
        }
        if (floor != null && !floor.isEmpty()) {
            sb.append(floor);
        }
        if (area != null && !area.isEmpty()) {
            sb.append(area);
        }
        return sb.length() == 0 ? locationCode : sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PlacementLocation that = (PlacementLocation) o;
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}

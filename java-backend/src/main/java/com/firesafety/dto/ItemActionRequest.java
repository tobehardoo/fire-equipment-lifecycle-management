package com.firesafety.dto;

/**
 * 器材动作请求。
 *
 * <p>启用与调拨只需要点位，待报废与报废只需要理由，共用一个请求体避免
 * 为每个动作各造一个只有一个字段的 DTO。
 */
public class ItemActionRequest {

    /**
     * 目标点位ID，启用与调拨时必填
     */
    private Long locationId;

    /**
     * 操作理由，待报废与报废时建议填写
     */
    private String reason;

    public Long getLocationId() {
        return locationId;
    }

    public void setLocationId(Long locationId) {
        this.locationId = locationId;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}

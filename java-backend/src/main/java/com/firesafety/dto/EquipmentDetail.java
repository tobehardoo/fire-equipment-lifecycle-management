package com.firesafety.dto;

import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.entity.LifecycleEvent;
import com.firesafety.entity.PlacementLocation;

import java.util.List;

/**
 * 器材详情：个体 + 型号 + 点位 + 完整履历。
 *
 * <p>一次返回四块，是因为"这台器材是什么、在哪、经历了什么"在业务上是一个整体，
 * 分三次查询会让前端把时间线拼错。
 */
public class EquipmentDetail {

    private EquipmentItem item;

    private EquipmentModel model;

    private PlacementLocation location;

    private List<LifecycleEvent> events;

    public EquipmentItem getItem() {
        return item;
    }

    public void setItem(EquipmentItem item) {
        this.item = item;
    }

    public EquipmentModel getModel() {
        return model;
    }

    public void setModel(EquipmentModel model) {
        this.model = model;
    }

    public PlacementLocation getLocation() {
        return location;
    }

    public void setLocation(PlacementLocation location) {
        this.location = location;
    }

    public List<LifecycleEvent> getEvents() {
        return events;
    }

    public void setEvents(List<LifecycleEvent> events) {
        this.events = events;
    }
}

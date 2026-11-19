package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDateTime;

/**
 * 器材履历事件。
 *
 * <p>只追加，不修改，不删除。它不继承 {@code BaseEntity}：履历一经写入就不该有
 * update_time 与逻辑删除标记，否则"不可篡改"这件事就只是口号。
 */
@TableName("lifecycle_event")
public class LifecycleEvent {

    /**
     * 事件ID
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 器材ID
     */
    @TableField("item_id")
    private Long itemId;

    /**
     * 事件类型，取值见 LifecycleEventTypeEnum
     */
    @TableField("event_type")
    private String eventType;

    /**
     * 变更前阶段
     */
    @TableField("from_status")
    private Integer fromStatus;

    /**
     * 变更后阶段
     */
    @TableField("to_status")
    private Integer toStatus;

    /**
     * 发生时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("occurred_at")
    private LocalDateTime occurredAt;

    /**
     * 操作人ID，Agent 发起时为对话用户
     */
    @TableField("operator_id")
    private Long operatorId;

    /**
     * 关联记录ID（采购单、巡检记录、维保记录等）
     */
    @TableField("related_id")
    private Long relatedId;

    /**
     * 关联记录类型
     */
    @TableField("related_type")
    private String relatedType;

    /**
     * 事件详情快照（JSON 文本）
     */
    private String detail;

    /**
     * 创建时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("create_time")
    private LocalDateTime createTime;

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

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public Integer getFromStatus() {
        return fromStatus;
    }

    public void setFromStatus(Integer fromStatus) {
        this.fromStatus = fromStatus;
    }

    public Integer getToStatus() {
        return toStatus;
    }

    public void setToStatus(Integer toStatus) {
        this.toStatus = toStatus;
    }

    public LocalDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(LocalDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }

    public Long getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(Long operatorId) {
        this.operatorId = operatorId;
    }

    public Long getRelatedId() {
        return relatedId;
    }

    public void setRelatedId(Long relatedId) {
        this.relatedId = relatedId;
    }

    public String getRelatedType() {
        return relatedType;
    }

    public void setRelatedType(String relatedType) {
        this.relatedType = relatedType;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}

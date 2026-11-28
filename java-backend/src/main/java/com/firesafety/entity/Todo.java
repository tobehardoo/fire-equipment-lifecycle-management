package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 待办实体类：主动巡检的落点。
 *
 * <p>待办只有"待处理"和"已处理"两种结局，不存在"忽略"——
 * 这正是它与普通提醒的区别。同一器材同一类型同一到期日只会存在一条待办，
 * 由 {@code uk_item_type_due} 唯一索引保证，重复巡检不会刷出一堆重复项。
 */
@TableName("todo")
public class Todo extends BaseEntity {

    /**
     * 待处理
     */
    public static final int STATUS_PENDING = 0;

    /**
     * 已处理
     */
    public static final int STATUS_HANDLED = 1;

    /**
     * 待办ID
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 器材ID
     */
    @TableField("item_id")
    private Long itemId;

    @TableField("location_at_creation")
    private Long locationAtCreation;

    /**
     * 类型，取值见 TodoTypeEnum
     */
    @TableField("todo_type")
    private String todoType;

    /**
     * 应完成日期
     */
    @JsonFormat(pattern = "yyyy-MM-dd")
    @TableField("due_date")
    private LocalDate dueDate;

    /**
     * 预警档位（30/15/7），超期后为 null
     */
    @TableField("alert_window")
    private Integer alertWindow;

    /**
     * 优先级（1-最高，5-最低）
     */
    private Integer priority;

    /**
     * 状态（0-待处理，1-已处理）
     */
    private Integer status;

    /**
     * 来源（SCHEDULED-定时巡检，AGENT-Agent生成，MANUAL-人工）
     */
    private String source;

    /**
     * 处理时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("handled_at")
    private LocalDateTime handledAt;

    /**
     * 处理人ID
     */
    @TableField("handled_by")
    private Long handledBy;

    /**
     * 是否已处理。
     */
    public boolean isHandled() {
        return status != null && status == STATUS_HANDLED;
    }

    /**
     * 是否已超期。超期待办在列表中必须优先展示。
     */
    public boolean isOverdue(LocalDate today) {
        return !isHandled() && dueDate != null && dueDate.isBefore(today);
    }

    /**
     * 距应完成日期剩余天数，负数表示已超期。
     */
    public Long daysRemaining(LocalDate today) {
        if (dueDate == null) {
            return null;
        }
        return ChronoUnit.DAYS.between(today, dueDate);
    }

    /**
     * 预警视野天数。
     *
     * <p>到期引擎生成待办、台账判定"临期"，必须用同一个口径；
     * 两处各写一个 30 会让"页面上标临期但待办里没有"这种不一致无法解释。
     */
    public static final int ALERT_WINDOW_DAYS = 30;

    /**
     * 计算预警档位：30/15/7 天三档，超期返回 null。
     *
     * <p>档位只降不升，避免同一件事反复"重新预警"造成告警疲劳。
     */
    public static Integer resolveAlertWindow(long daysRemaining) {
        if (daysRemaining < 0) {
            return null;
        }
        if (daysRemaining <= 7) {
            return 7;
        }
        if (daysRemaining <= 15) {
            return 15;
        }
        if (daysRemaining <= ALERT_WINDOW_DAYS) {
            return ALERT_WINDOW_DAYS;
        }
        return null;
    }

    /**
     * 计算优先级：1 最高，5 最低。
     *
     * <p>超期本身就是合规事件，必须排在所有未超期事项之前；
     * 剩余天数越少越急，与预警档位保持一致的粒度。
     */
    public static int resolvePriority(long daysRemaining) {
        if (daysRemaining < 0) {
            return 1;
        }
        if (daysRemaining <= 7) {
            return 2;
        }
        if (daysRemaining <= 15) {
            return 3;
        }
        if (daysRemaining <= 30) {
            return 4;
        }
        return 5;
    }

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

    public Long getLocationAtCreation() {
        return locationAtCreation;
    }

    public void setLocationAtCreation(Long locationAtCreation) {
        this.locationAtCreation = locationAtCreation;
    }

    public String getTodoType() {
        return todoType;
    }

    public void setTodoType(String todoType) {
        this.todoType = todoType;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public Integer getAlertWindow() {
        return alertWindow;
    }

    public void setAlertWindow(Integer alertWindow) {
        this.alertWindow = alertWindow;
    }

    public Integer getPriority() {
        return priority;
    }

    public void setPriority(Integer priority) {
        this.priority = priority;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public LocalDateTime getHandledAt() {
        return handledAt;
    }

    public void setHandledAt(LocalDateTime handledAt) {
        this.handledAt = handledAt;
    }

    public Long getHandledBy() {
        return handledBy;
    }

    public void setHandledBy(Long handledBy) {
        this.handledBy = handledBy;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Todo todo = (Todo) o;
        return id != null && id.equals(todo.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}

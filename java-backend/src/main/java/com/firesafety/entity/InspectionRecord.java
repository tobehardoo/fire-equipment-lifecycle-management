package com.firesafety.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDateTime;

/**
 * 巡检记录。
 *
 * <p>巡检仅记录检查结论。异常器材暂停计入可用台数，后续阶段由整改流程决定。
 */
@TableName("inspection_record")
public class InspectionRecord extends BaseEntity {

    /** 结果正常 */
    public static final int RESULT_NORMAL = 1;

    /** 结果异常 */
    public static final int RESULT_ABNORMAL = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 器材ID
     */
    @TableField("item_id")
    private Long itemId;

    /**
     * 巡检人ID
     */
    @TableField("inspector_id")
    private Long inspectorId;

    /**
     * 巡检时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonDeserialize(using = com.firesafety.common.CustomLocalDateTimeDeserializer.class)
    @TableField("inspected_at")
    private LocalDateTime inspectedAt;

    /**
     * 结果（1-正常，2-异常）
     */
    private Integer result;

    /**
     * 异常描述
     */
    @TableField("anomaly_desc")
    private String anomalyDesc;

    /**
     * 现场照片路径
     */
    @TableField("photo_path")
    private String photoPath;

    /**
     * 来源（MANUAL-人工录入，AGENT_DRAFT-Agent 预填待确认）
     */
    private String source;

    /**
     * 关联待办ID
     */
    @TableField("todo_id")
    private Long todoId;

    /** 新建异常巡检时返回对应整改编号。 */
    @TableField(exist = false)
    private Long remediationId;

    public boolean isAbnormal() {
        return result != null && result == RESULT_ABNORMAL;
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

    public Long getInspectorId() {
        return inspectorId;
    }

    public void setInspectorId(Long inspectorId) {
        this.inspectorId = inspectorId;
    }

    public LocalDateTime getInspectedAt() {
        return inspectedAt;
    }

    public void setInspectedAt(LocalDateTime inspectedAt) {
        this.inspectedAt = inspectedAt;
    }

    public Integer getResult() {
        return result;
    }

    public void setResult(Integer result) {
        this.result = result;
    }

    public String getAnomalyDesc() {
        return anomalyDesc;
    }

    public void setAnomalyDesc(String anomalyDesc) {
        this.anomalyDesc = anomalyDesc;
    }

    public String getPhotoPath() {
        return photoPath;
    }

    public void setPhotoPath(String photoPath) {
        this.photoPath = photoPath;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public Long getTodoId() {
        return todoId;
    }

    public void setTodoId(Long todoId) {
        this.todoId = todoId;
    }

    public Long getRemediationId() {
        return remediationId;
    }

    public void setRemediationId(Long remediationId) {
        this.remediationId = remediationId;
    }
}

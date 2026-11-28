package com.firesafety.dto;

/**
 * 巡检提交请求。
 */
public class InspectionRequest {

    /**
     * 器材ID
     */
    private Long itemId;

    /** 从待办提交时携带待办ID，防止重复处理同一项。 */
    private Long todoId;

    /**
     * 巡检人ID
     */
    private Long inspectorId;

    /**
     * 结果（1-正常，2-异常）
     */
    private Integer result;

    /**
     * 异常描述，结果异常时必填
     */
    private String anomalyDesc;

    /**
     * 现场照片路径
     */
    private String photoPath;

    /** 新建异常巡检时上传的照片。 */
    private String photoBase64;

    /**
     * 来源（MANUAL / AGENT_DRAFT）
     */
    private String source;

    public Long getItemId() {
        return itemId;
    }

    public void setItemId(Long itemId) {
        this.itemId = itemId;
    }

    public Long getTodoId() {
        return todoId;
    }

    public void setTodoId(Long todoId) {
        this.todoId = todoId;
    }

    public Long getInspectorId() {
        return inspectorId;
    }

    public void setInspectorId(Long inspectorId) {
        this.inspectorId = inspectorId;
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

    public String getPhotoBase64() {
        return photoBase64;
    }

    public void setPhotoBase64(String photoBase64) {
        this.photoBase64 = photoBase64;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }
}

package com.motorparts.common.enums;

/**
 * 待办类型枚举。
 *
 * <p>待办是主动巡检的落点：定时任务发现器材临期或超期时生成待办，
 * 由人处理后关闭。系统不做消息推送，见 docs/adr/0004。
 */
public enum TodoTypeEnum {

    /** 检验：到期需做巡检 */
    INSPECTION("INSPECTION", "检验"),

    /** 维保：到期需充装、换件或试压 */
    MAINTENANCE("MAINTENANCE", "维保"),

    /** 报废：超龄或检验不合格需退出管理 */
    SCRAP("SCRAP", "报废");

    private final String code;
    private final String description;

    TodoTypeEnum(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public String getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }

    public static TodoTypeEnum getByCode(String code) {
        if (code == null) {
            return null;
        }
        for (TodoTypeEnum type : values()) {
            if (type.getCode().equals(code)) {
                return type;
            }
        }
        return null;
    }
}

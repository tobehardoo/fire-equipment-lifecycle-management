package com.firesafety.common.enums;

import com.firesafety.entity.EquipmentItem;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * 合规风险五态。
 *
 * <p>五态与 {@code CONTEXT.md} 的领域词汇一一对应：超期、超龄未报废、点位缺失
 * 是三类合规事实，临期只是"应该做但还没到日子"，正常是其余情况。
 *
 * <p>判定只在这里实现一次：台账的展示列、风险筛选、排序都调 {@link #classify}，
 * 不允许前端或 SQL 再写一份，否则同一个"临期"会在两个地方给出不同答案。
 *
 * <p>{@code severity} 越小越紧急，同时用于默认排序与多事实并存时的取值优先级。
 */
public enum ComplianceRisk {

    /** 已过应做处置日期仍未处置：合规事件，必须留痕。 */
    OVER("over", "超期", 0),

    /** 超过报废期限但仍在流转：合规事件。 */
    AGED("aged", "超龄未报废", 1),

    /** 在用却没有点位：台账定位失效，属于数据完整性缺陷。 */
    NO_LOCATION("noloc", "点位缺失", 2),

    /** 距下次应做处置的天数已进入预警窗口。 */
    DUE_SOON("soon", "临期", 3),

    /** 其余情况，含在库未启用、维保中、已报废等不产生检验义务的阶段。 */
    OK("ok", "正常", 4);

    private final String code;

    private final String label;

    private final int severity;

    ComplianceRisk(String code, String label, int severity) {
        this.code = code;
        this.label = label;
        this.severity = severity;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public int getSeverity() {
        return severity;
    }

    /**
     * 判定一台器材当前的风险等级。
     *
     * <p>多类事实并存时取更紧急的一个：超期 &gt; 超龄未报废 &gt; 点位缺失 &gt; 临期。
     * 在库、待报废、已报废不产生检验义务，只有"超龄未报废"仍对它们生效。
     *
     * @param item            器材（或含型号点位名称的视图对象）
     * @param today           判定基准日
     * @param alertWindowDays 预警窗口天数，与到期引擎共用 {@code Todo.ALERT_WINDOW_DAYS}
     */
    public static ComplianceRisk classify(EquipmentItem item, LocalDate today, int alertWindowDays) {
        if (item == null || item.getStatus() == null) {
            return OK;
        }
        int status = item.getStatus();
        boolean inUse = status == EquipmentStatusEnum.IN_USE.getCode();
        boolean stillInService = status != EquipmentStatusEnum.PENDING_SCRAP.getCode()
                && status != EquipmentStatusEnum.SCRAPPED.getCode();

        LocalDate due = earliestDue(item.getNextInspectionAt(), item.getNextMaintenanceAt());
        if (inUse && due != null && due.isBefore(today)) {
            return OVER;
        }
        if (stillInService && item.getExpireAt() != null && item.getExpireAt().isBefore(today)) {
            return AGED;
        }
        if (inUse && item.getLocationId() == null) {
            return NO_LOCATION;
        }
        if (inUse && due != null && !due.isAfter(today.plusDays(alertWindowDays))) {
            return DUE_SOON;
        }
        return OK;
    }

    /**
     * 距最近一次应做处置的剩余天数；负数表示已超期，无应做处置时返回 {@code null}。
     *
     * <p>"下次处置"取检验与维保中更早的一个——对使用者而言先到的那件事才是下一件事。
     */
    public static Long daysToDue(EquipmentItem item, LocalDate today) {
        LocalDate due = earliestDue(item.getNextInspectionAt(), item.getNextMaintenanceAt());
        return due == null ? null : ChronoUnit.DAYS.between(today, due);
    }

    /** 按编码查风险，未知编码返回 {@link #OK}，用于反查 severity 做排序。 */
    public static ComplianceRisk ofCode(String code) {
        if (code == null) {
            return OK;
        }
        for (ComplianceRisk risk : values()) {
            if (risk.code.equals(code)) {
                return risk;
            }
        }
        return OK;
    }

    /** 是否为合法风险编码，供入参校验使用。 */
    public static boolean isCode(String code) {
        if (code == null) {
            return false;
        }
        for (ComplianceRisk risk : values()) {
            if (risk.code.equals(code)) {
                return true;
            }
        }
        return false;
    }

    private static LocalDate earliestDue(LocalDate first, LocalDate second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isBefore(second) ? first : second;
    }
}

package com.firesafety.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.firesafety.common.PageResult;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 查询时点的台账风险快照。汇总覆盖整个范围，只有器材明细受风险档位和分页影响。
 */
public record ComplianceRiskReport(
        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate asOf,
        Scope scope,
        long total,
        Map<String, Long> riskCounts,
        Map<Integer, Long> dueWindows,
        List<LocationSummary> locations,
        PageResult<Item> items
) {
    public record Scope(Long modelId, Long locationId) {
    }

    public record LocationSummary(Long locationId, String locationName, long total, long attentionCount,
                                  long overdueCount) {
    }

    public record Item(Long id, String equipmentNo, String modelName, Long locationId, String locationName,
                       Integer status, String riskLevel, Long daysToDue, Integer dueWindow,
                       LocalDate nextInspectionAt, LocalDate nextMaintenanceAt, LocalDate expireAt) {
    }
}

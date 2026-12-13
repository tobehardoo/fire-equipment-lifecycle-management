package com.firesafety.service;

import com.firesafety.common.PageResult;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.ComplianceRisk;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.ComplianceRiskReport;
import com.firesafety.dto.ComplianceRiskReport.Item;
import com.firesafety.dto.ComplianceRiskReport.LocationSummary;
import com.firesafety.dto.EquipmentItemView;
import com.firesafety.entity.Todo;
import com.firesafety.mapper.EquipmentItemMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 定位当前的风险器材，不从现有台账重建历史风险。
 */
@Service
public class ComplianceRiskReportService {
    private static final List<Integer> DUE_WINDOWS = List.of(7, 15, Todo.ALERT_WINDOW_DAYS);
    private static final Comparator<Item> ITEM_ORDER = Comparator
            .comparingInt((Item item) -> ComplianceRisk.ofCode(item.riskLevel()).getSeverity())
            .thenComparing(Item::daysToDue, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Item::equipmentNo);
    private static final Comparator<LocationSummary> LOCATION_ORDER = Comparator
            .comparingLong(LocationSummary::attentionCount).reversed()
            .thenComparing(LocationSummary::locationId, Comparator.nullsLast(Comparator.naturalOrder()));

    private final EquipmentItemMapper equipmentMapper;

    public ComplianceRiskReportService(EquipmentItemMapper equipmentMapper) {
        this.equipmentMapper = equipmentMapper;
    }

    public ComplianceRiskReport riskReport(Long modelId, Long locationId, String riskLevel, Integer dueWindow,
                                           long current, long size) {
        return riskReportAt(modelId, locationId, riskLevel, dueWindow, current, size, LocalDate.now(), null);
    }

    public ComplianceRiskReport riskReport(Long modelId, Long locationId, String riskLevel, Integer dueWindow,
                                           long current, long size, List<Long> scopedLocationIds) {
        return riskReportAt(modelId, locationId, riskLevel, dueWindow, current, size, LocalDate.now(), scopedLocationIds);
    }

    ComplianceRiskReport riskReportAt(Long modelId, Long locationId, String riskLevel, Integer dueWindow,
                                      long current, long size, LocalDate asOf) {
        return riskReportAt(modelId, locationId, riskLevel, dueWindow, current, size, asOf, null);
    }

    ComplianceRiskReport riskReportAt(Long modelId, Long locationId, String riskLevel, Integer dueWindow,
                                      long current, long size, LocalDate asOf, List<Long> scopedLocationIds) {
        validateFilters(riskLevel, dueWindow);
        var scope = BusinessDataScope.current();
        if (locationId != null) {
            scope.requireLocation(locationId);
        }
        List<Long> effectiveLocations = scopedLocationIds != null
                ? scopedLocationIds
                : (scope.restricted() ? scope.locationIds() : null);
        List<EquipmentItemView> rows = effectiveLocations != null
                ? equipmentMapper.selectViewListInLocations(null, modelId, locationId, null, effectiveLocations)
                : equipmentMapper.selectViewList(null, modelId, locationId, null);

        Map<String, Long> risks = new LinkedHashMap<>();
        for (ComplianceRisk risk : ComplianceRisk.values()) {
            risks.put(risk.getCode(), 0L);
        }
        Map<Integer, Long> windows = new LinkedHashMap<>();
        for (Integer window : DUE_WINDOWS) {
            windows.put(window, 0L);
        }
        Map<Long, LocationSummary> locations = new HashMap<>();
        List<Item> details = new ArrayList<>();
        for (EquipmentItemView row : rows) {
            ComplianceRisk risk = ComplianceRisk.classify(row, asOf, Todo.ALERT_WINDOW_DAYS);
            Long daysToDue = ComplianceRisk.daysToDue(row, asOf);
            Integer window = risk == ComplianceRisk.DUE_SOON ? Todo.resolveAlertWindow(daysToDue) : null;
            risks.merge(risk.getCode(), 1L, Long::sum);
            if (window != null) {
                windows.merge(window, 1L, Long::sum);
            }
            countLocation(locations, row, risk);

            if ((riskLevel == null || risk.getCode().equals(riskLevel))
                    && (dueWindow == null || dueWindow.equals(window))) {
                details.add(new Item(row.getId(), row.getEquipmentNo(), row.getModelName(),
                        row.getLocationId(), row.getLocationName(), row.getStatus(), risk.getCode(), daysToDue,
                        window, row.getNextInspectionAt(), row.getNextMaintenanceAt(), row.getExpireAt()));
            }
        }
        details.sort(ITEM_ORDER);

        return new ComplianceRiskReport(asOf, new ComplianceRiskReport.Scope(modelId, locationId),
                rows.size(), risks, windows, locations.values().stream().sorted(LOCATION_ORDER).toList(),
                detailPage(details, current, size));
    }

    private void validateFilters(String riskLevel, Integer dueWindow) {
        if (riskLevel != null && !ComplianceRisk.isCode(riskLevel)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "未知的风险等级");
        }
        if (dueWindow != null && !DUE_WINDOWS.contains(dueWindow)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "预警档位应为 7、15 或 30 天");
        }
        if (riskLevel != null && dueWindow != null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择风险等级或预警档位");
        }
    }

    private void countLocation(Map<Long, LocationSummary> locations, EquipmentItemView row, ComplianceRisk risk) {
        Long locationId = row.getLocationId();
        String locationName = locationId == null ? "未绑定点位"
                : Objects.requireNonNullElse(row.getLocationName(), "点位 #" + locationId);
        locations.merge(locationId,
                new LocationSummary(locationId, locationName, 1, risk == ComplianceRisk.OK ? 0 : 1,
                        risk == ComplianceRisk.OVER ? 1 : 0),
                (existing, addition) -> new LocationSummary(locationId, existing.locationName(),
                        existing.total() + addition.total(), existing.attentionCount() + addition.attentionCount(),
                        existing.overdueCount() + addition.overdueCount()));
    }

    private PageResult<Item> detailPage(List<Item> items, long current, long size) {
        long page = Math.max(current, 1);
        long pageSize = Math.min(size > 0 ? size : 10, 100);
        int total = items.size();
        if (page - 1 > total / pageSize) {
            return PageResult.of(page, pageSize, (long) total, List.of());
        }
        long offset = (page - 1) * pageSize;
        return PageResult.of(page, pageSize, (long) total,
                List.copyOf(items.subList((int) offset, (int) Math.min(offset + pageSize, total))));
    }
}

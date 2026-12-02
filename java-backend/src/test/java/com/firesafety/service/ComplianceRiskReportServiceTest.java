package com.firesafety.service;

import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.ComplianceRiskReport;
import com.firesafety.dto.EquipmentItemView;
import com.firesafety.mapper.EquipmentItemMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ComplianceRiskReportServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 8, 12);

    private final EquipmentItemMapper equipment = mock(EquipmentItemMapper.class);
    private final ComplianceRiskReportService service = new ComplianceRiskReportService(equipment);

    @Test
    void countsRiskAndDueWindowsFromTheSameScopedItems() {
        EquipmentItemView aged = item(4, 5);
        aged.setExpireAt(TODAY.minusDays(1));
        EquipmentItemView withoutLocation = item(8, 2);
        withoutLocation.setLocationId(null);
        withoutLocation.setLocationName(null);
        EquipmentItemView inStock = item(10, -5);
        inStock.setStatus(20);
        when(equipment.selectViewList(null, 19L, null, null)).thenReturn(List.of(
                item(1, -1), item(2, 0), item(3, 7), aged, item(5, 8), item(6, 15),
                item(7, 16), withoutLocation, item(9, 30), inStock, item(11, 31)));

        ComplianceRiskReport report = service.riskReportAt(19L, null, null, 7, 2, 1, TODAY);

        assertThat(report.asOf()).isEqualTo(TODAY);
        assertThat(report.scope().modelId()).isEqualTo(19L);
        assertThat(report.total()).isEqualTo(11);
        assertThat(report.riskCounts()).containsExactlyInAnyOrderEntriesOf(
                Map.of("over", 1L, "aged", 1L, "noloc", 1L, "soon", 6L, "ok", 2L));
        assertThat(report.dueWindows()).containsExactlyInAnyOrderEntriesOf(Map.of(7, 2L, 15, 2L, 30, 2L));
        assertThat(report.items().getTotal()).isEqualTo(2);
        assertThat(report.items().getRecords()).extracting(ComplianceRiskReport.Item::equipmentNo)
                .containsExactly("FE-003");
        assertThat(report.locations()).hasSize(2);
        assertThat(report.locations().get(0).total()).isEqualTo(10);
        assertThat(report.locations().get(0).attentionCount()).isEqualTo(8);
        assertThat(report.locations().get(0).overdueCount()).isEqualTo(1);
        assertThat(report.locations().get(1).locationId()).isNull();
        assertThat(report.locations().get(1).overdueCount()).isZero();
    }

    @Test
    void veryLargePageKeepsScopeTotalsAndReturnsNoDetails() {
        when(equipment.selectViewList(null, null, 7L, null)).thenReturn(List.of(item(1, -1), item(2, 0)));

        ComplianceRiskReport report = service.riskReportAt(null, 7L, "over", null, Long.MAX_VALUE, 10, TODAY);

        assertThat(report.total()).isEqualTo(2);
        assertThat(report.locations().get(0).overdueCount()).isEqualTo(1);
        assertThat(report.items().getTotal()).isEqualTo(1);
        assertThat(report.items().getRecords()).isEmpty();
    }

    @Test
    void conflictingOrUnknownFiltersDoNotQueryEquipment() {
        assertThatThrownBy(() -> service.riskReportAt(null, null, "ok", 7, 1, 10, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.riskReportAt(null, null, null, 45, 1, 10, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.riskReportAt(null, null, "warning", null, 1, 10, TODAY))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(equipment);
    }

    private EquipmentItemView item(long id, long dueDays) {
        EquipmentItemView item = new EquipmentItemView();
        item.setId(id);
        item.setEquipmentNo("FE-%03d".formatted(id));
        item.setStatus(30);
        item.setLocationId(7L);
        item.setLocationName("东侧大厅");
        item.setNextInspectionAt(TODAY.plusDays(dueDays));
        return item;
    }
}

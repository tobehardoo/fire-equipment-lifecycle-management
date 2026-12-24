package com.firesafety.service;

import com.firesafety.entity.EquipmentItem;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class PublicDisplayServiceTest {
    @Test
    void classifyEquipmentStateMatchesComplianceRiskEngine() {
        LocalDate today = LocalDate.of(2026, 12, 14);

        EquipmentItem aged = new EquipmentItem();
        aged.setStatus(30);
        aged.setLocationId(1L);
        aged.setExpireAt(today.minusDays(1));
        aged.setNextInspectionAt(today.plusDays(60));
        assertThat(PublicDisplayService.classifyEquipmentState(false, aged, today)).isEqualTo("overdue");

        EquipmentItem maintOverdue = new EquipmentItem();
        maintOverdue.setStatus(30);
        maintOverdue.setLocationId(1L);
        maintOverdue.setNextInspectionAt(today.plusDays(60));
        maintOverdue.setNextMaintenanceAt(today.minusDays(2));
        assertThat(PublicDisplayService.classifyEquipmentState(false, maintOverdue, today)).isEqualTo("overdue");

        EquipmentItem dueSoon = new EquipmentItem();
        dueSoon.setStatus(30);
        dueSoon.setLocationId(1L);
        dueSoon.setNextInspectionAt(today.plusDays(15));
        assertThat(PublicDisplayService.classifyEquipmentState(false, dueSoon, today)).isEqualTo("dueSoon");

        EquipmentItem normal = new EquipmentItem();
        normal.setStatus(30);
        normal.setLocationId(1L);
        normal.setNextInspectionAt(today.plusDays(90));
        assertThat(PublicDisplayService.classifyEquipmentState(false, normal, today)).isEqualTo("normal");
        assertThat(PublicDisplayService.classifyEquipmentState(true, normal, today)).isEqualTo("abnormal");

        EquipmentItem inMaintenance = new EquipmentItem();
        inMaintenance.setStatus(40);
        inMaintenance.setLocationId(1L);
        assertThat(PublicDisplayService.classifyEquipmentState(false, inMaintenance, today)).isEqualTo("abnormal");

        EquipmentItem pendingScrap = new EquipmentItem();
        pendingScrap.setStatus(50);
        pendingScrap.setLocationId(1L);
        assertThat(PublicDisplayService.classifyEquipmentState(false, pendingScrap, today)).isEqualTo("abnormal");
    }
}

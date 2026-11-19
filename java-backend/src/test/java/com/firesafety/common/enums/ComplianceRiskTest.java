package com.firesafety.common.enums;

import com.firesafety.entity.EquipmentItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 合规风险判定的规则测试。
 *
 * <p>这套规则同时决定台账上的红黄标签、风险筛选结果和默认排序，
 * 一旦判错就是"该处理的没排前面"。所以五态各自的边界、以及多事实并存时的
 * 优先级必须有断言，而不是靠肉眼点一遍。
 */
class ComplianceRiskTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 19);

    private static final int WINDOW = 30;

    private static EquipmentItem item(int status, Long locationId, LocalDate nextInspection,
                                      LocalDate nextMaintenance, LocalDate expireAt) {
        EquipmentItem item = new EquipmentItem();
        item.setStatus(status);
        item.setLocationId(locationId);
        item.setNextInspectionAt(nextInspection);
        item.setNextMaintenanceAt(nextMaintenance);
        item.setExpireAt(expireAt);
        return item;
    }

    private static ComplianceRisk classify(EquipmentItem item) {
        return ComplianceRisk.classify(item, TODAY, WINDOW);
    }

    @Test
    @DisplayName("在用且检验日已过：超期优先于一切")
    void overdueWinsOverEverything() {
        EquipmentItem inUse = item(30, 1L, TODAY.minusDays(1), null, TODAY.minusDays(400));
        assertEquals(ComplianceRisk.OVER, classify(inUse));
    }

    @Test
    @DisplayName("越过报废期限但未进报废流程：超龄未报废")
    void beyondServiceLifeIsAged() {
        EquipmentItem aged = item(30, 1L, TODAY.plusDays(200), null, TODAY.minusDays(1));
        assertEquals(ComplianceRisk.AGED, classify(aged));
    }

    @Test
    @DisplayName("在用却没有点位：点位缺失优先于临期")
    void missingLocationOutranksDueSoon() {
        EquipmentItem noLocation = item(30, null, TODAY.plusDays(3), null, null);
        assertEquals(ComplianceRisk.NO_LOCATION, classify(noLocation));
    }

    @Test
    @DisplayName("预警窗口边界：今天到期仍是临期，第 31 天才回到正常")
    void dueSoonWindowBoundary() {
        assertEquals(ComplianceRisk.DUE_SOON, classify(item(30, 1L, TODAY, null, null)));
        assertEquals(ComplianceRisk.DUE_SOON, classify(item(30, 1L, TODAY.plusDays(30), null, null)));
        assertEquals(ComplianceRisk.OK, classify(item(30, 1L, TODAY.plusDays(31), null, null)));
    }

    @Test
    @DisplayName("不产生检验义务的阶段不算超期或临期")
    void nonInUseStagesHaveNoDueRisk() {
        // 在库：尚未启用，没有点位也正常
        assertEquals(ComplianceRisk.OK, classify(item(20, null, TODAY.minusDays(5), null, null)));
        // 维保中：不参与检验到期判定
        assertEquals(ComplianceRisk.OK, classify(item(40, 1L, TODAY.minusDays(5), null, null)));
    }

    @Test
    @DisplayName("待报废与已报废不再判超龄")
    void scrappingStagesSkipAgeRisk() {
        assertEquals(ComplianceRisk.OK, classify(item(50, 1L, null, null, TODAY.minusDays(10))));
        assertEquals(ComplianceRisk.OK, classify(item(60, 1L, null, null, TODAY.minusDays(10))));
    }

    @Test
    @DisplayName("剩余天数取检验与维保中更早的一个")
    void daysToDueUsesEarlierDeadline() {
        EquipmentItem both = item(30, 1L, TODAY.plusDays(12), TODAY.plusDays(6), null);
        assertEquals(6L, ComplianceRisk.daysToDue(both, TODAY));

        EquipmentItem onlyMaintenance = item(30, 1L, null, TODAY.plusDays(4), null);
        assertEquals(4L, ComplianceRisk.daysToDue(onlyMaintenance, TODAY));

        EquipmentItem neither = item(30, 1L, null, null, null);
        assertNull(ComplianceRisk.daysToDue(neither, TODAY));
        assertEquals(ComplianceRisk.OK, classify(neither));
    }

    @Test
    @DisplayName("超期天数为负，且 severity 决定排序先后")
    void negativeDaysAndSeverityOrder() {
        EquipmentItem overdue = item(30, 1L, TODAY.minusDays(9), null, null);
        assertEquals(-9L, ComplianceRisk.daysToDue(overdue, TODAY));

        assertTrue(ComplianceRisk.OVER.getSeverity() < ComplianceRisk.AGED.getSeverity());
        assertTrue(ComplianceRisk.AGED.getSeverity() < ComplianceRisk.NO_LOCATION.getSeverity());
        assertTrue(ComplianceRisk.NO_LOCATION.getSeverity() < ComplianceRisk.DUE_SOON.getSeverity());
        assertTrue(ComplianceRisk.DUE_SOON.getSeverity() < ComplianceRisk.OK.getSeverity());
    }

    @Test
    @DisplayName("未知风险编码不参与筛选，也不会被当成合法入参")
    void unknownCodeIsRejected() {
        assertTrue(ComplianceRisk.isCode("over"));
        assertTrue(!ComplianceRisk.isCode("OVER"));
        assertTrue(!ComplianceRisk.isCode(null));
        assertEquals(ComplianceRisk.OK, ComplianceRisk.ofCode("nonsense"));
    }
}

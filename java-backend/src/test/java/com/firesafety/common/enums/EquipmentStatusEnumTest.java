package com.firesafety.common.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生命周期状态机测试。
 *
 * <p>这些规则是整个系统的合规底线：跃迁一旦放宽，会出现"已报废器材被重新启用"
 * 或"未入库器材直接挂到点位上"这类无法追溯的错误，因此逐条钉住。
 */
class EquipmentStatusEnumTest {

    @Test
    @DisplayName("在库可启用，也可因验收不合格直接报废")
    void inStockCanBeEnabledOrScrapped() {
        assertTrue(EquipmentStatusEnum.IN_STOCK.canTransitionTo(EquipmentStatusEnum.IN_USE));
        assertTrue(EquipmentStatusEnum.IN_STOCK.canTransitionTo(EquipmentStatusEnum.PENDING_SCRAP));
    }

    @Test
    @DisplayName("待入库不能直接跳到在用，必须先入库")
    void pendingInboundCannotJumpToInUse() {
        assertFalse(EquipmentStatusEnum.PENDING_INBOUND.canTransitionTo(EquipmentStatusEnum.IN_USE));
        assertTrue(EquipmentStatusEnum.PENDING_INBOUND.canTransitionTo(EquipmentStatusEnum.IN_STOCK));
    }

    @Test
    @DisplayName("在用不能退回在库，离开点位应当用调拨表达")
    void inUseCannotGoBackToInStock() {
        assertFalse(EquipmentStatusEnum.IN_USE.canTransitionTo(EquipmentStatusEnum.IN_STOCK));
    }

    @Test
    @DisplayName("在用可送维保、可直接标记待报废")
    void inUseCanMaintainOrPendingScrap() {
        assertTrue(EquipmentStatusEnum.IN_USE.canTransitionTo(EquipmentStatusEnum.UNDER_MAINTENANCE));
        assertTrue(EquipmentStatusEnum.IN_USE.canTransitionTo(EquipmentStatusEnum.PENDING_SCRAP));
    }

    @Test
    @DisplayName("待报废可复检回到在用，也可送修或最终报废")
    void pendingScrapCanRecoverOrScrap() {
        assertTrue(EquipmentStatusEnum.PENDING_SCRAP.canTransitionTo(EquipmentStatusEnum.IN_USE));
        assertTrue(EquipmentStatusEnum.PENDING_SCRAP.canTransitionTo(EquipmentStatusEnum.UNDER_MAINTENANCE));
        assertTrue(EquipmentStatusEnum.PENDING_SCRAP.canTransitionTo(EquipmentStatusEnum.SCRAPPED));
    }

    @Test
    @DisplayName("已报废是终态，不接受任何跃迁")
    void scrappedIsTerminal() {
        assertTrue(EquipmentStatusEnum.SCRAPPED.isTerminal());
        for (EquipmentStatusEnum target : EquipmentStatusEnum.values()) {
            assertFalse(EquipmentStatusEnum.SCRAPPED.canTransitionTo(target),
                    "已报废不应能跃迁到 " + target);
        }
    }

    @Test
    @DisplayName("同阶段跃迁一律非法，避免产生无意义的履历事件")
    void sameStatusIsNotATransition() {
        for (EquipmentStatusEnum status : EquipmentStatusEnum.values()) {
            assertFalse(status.canTransitionTo(status), status + " 不应允许自我跃迁");
        }
    }

    @Test
    @DisplayName("只有在用器材计入可用台数")
    void onlyInUseIsCountable() {
        for (EquipmentStatusEnum status : EquipmentStatusEnum.values()) {
            assertEquals(status == EquipmentStatusEnum.IN_USE, status.isCountable(),
                    status + " 的可用台数判定不符合预期");
        }
    }

    @Test
    @DisplayName("在用与待报废必须有归属点位")
    void locationRequiredForInUseAndPendingScrap() {
        assertTrue(EquipmentStatusEnum.IN_USE.requiresLocation());
        assertTrue(EquipmentStatusEnum.PENDING_SCRAP.requiresLocation());
        assertFalse(EquipmentStatusEnum.IN_STOCK.requiresLocation());
        assertFalse(EquipmentStatusEnum.SCRAPPED.requiresLocation());
    }

    @Test
    @DisplayName("编码与枚举可互相还原")
    void codeRoundTrip() {
        for (EquipmentStatusEnum status : EquipmentStatusEnum.values()) {
            assertEquals(status, EquipmentStatusEnum.getByCode(status.getCode()));
        }
        assertEquals(null, EquipmentStatusEnum.getByCode(99));
    }
}

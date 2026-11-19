package com.firesafety.common.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采购申请状态机测试。
 *
 * <p>链路是单向的：申请 → 批准 → 转单，或申请 → 驳回。跳步会让
 * "这笔钱是谁批的"失去依据，因此每条非法跃迁都要钉住。
 */
class PurchaseRequestStatusEnumTest {

    @Test
    @DisplayName("待审批只能被批准或驳回，不能直接转单")
    void pendingCanOnlyBeApprovedOrRejected() {
        assertTrue(PurchaseRequestStatusEnum.PENDING.canTransitionTo(PurchaseRequestStatusEnum.APPROVED));
        assertTrue(PurchaseRequestStatusEnum.PENDING.canTransitionTo(PurchaseRequestStatusEnum.REJECTED));
        assertFalse(PurchaseRequestStatusEnum.PENDING.canTransitionTo(PurchaseRequestStatusEnum.CONVERTED));
    }

    @Test
    @DisplayName("已批准只能转采购单")
    void approvedCanOnlyConvert() {
        assertTrue(PurchaseRequestStatusEnum.APPROVED.canTransitionTo(PurchaseRequestStatusEnum.CONVERTED));
        assertFalse(PurchaseRequestStatusEnum.APPROVED.canTransitionTo(PurchaseRequestStatusEnum.REJECTED));
    }

    @Test
    @DisplayName("已驳回与已转单都是终态")
    void rejectedAndConvertedAreTerminal() {
        for (PurchaseRequestStatusEnum target : PurchaseRequestStatusEnum.values()) {
            assertFalse(PurchaseRequestStatusEnum.REJECTED.canTransitionTo(target),
                    "已驳回不应能跃迁到 " + target);
            assertFalse(PurchaseRequestStatusEnum.CONVERTED.canTransitionTo(target),
                    "已转单不应能跃迁到 " + target);
        }
    }

    @Test
    @DisplayName("同状态不算跃迁")
    void sameStatusIsNotATransition() {
        for (PurchaseRequestStatusEnum status : PurchaseRequestStatusEnum.values()) {
            assertFalse(status.canTransitionTo(status));
        }
    }
}

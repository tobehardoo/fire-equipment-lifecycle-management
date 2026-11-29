package com.firesafety.service;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FacilityCaseRulesTest {
    @Test
    void anAreaStaysAffectedWhileAnyVerifiedSourceRemains() {
        assertThat(FacilityCaseRules.openImpactCount(List.of("RESTORED", "REINSPECTION_PASSED", "ACTIVE")))
                .isEqualTo(2);
        assertThat(FacilityCaseRules.openImpactCount(List.of("RESTORED", "RESTORED"))).isZero();
    }

    @Test
    void thePersonWhoSubmittedReinspectionCannotConfirmIt() {
        assertThatThrownBy(() -> FacilityCaseRules.requireIndependentConfirmation(9L, 9L))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ResultCode.FORBIDDEN.getCode()));
        assertThatCode(() -> FacilityCaseRules.requireIndependentConfirmation(10L, 9L)).doesNotThrowAnyException();
    }

    @Test
    void actualExecutionRequiresTheLatestApprovedVersionAndItsCurrentTimeWindow() {
        LocalDateTime start = LocalDateTime.of(2026, 10, 1, 8, 0);
        LocalDateTime end = start.plusHours(3);
        assertThatCode(() -> FacilityCaseRules.requireExecution(2, 2, "APPROVED", start, end, start))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> FacilityCaseRules.requireExecution(1, 2, "APPROVED", start, end, start))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> FacilityCaseRules.requireExecution(2, 2, "PENDING", start, end, start))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> FacilityCaseRules.requireExecution(2, 2, "APPROVED", start, end, start.minusSeconds(1)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> FacilityCaseRules.requireExecution(2, 2, "APPROVED", start, end, end))
                .isInstanceOf(BusinessException.class);
    }
}

package com.firesafety.service;

import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.LocationCoverageReport.Coverage;
import com.firesafety.dto.LocationCoverageReport.Requirement;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.firesafety.common.enums.EquipmentCategoryEnum.FIRE_EXTINGUISHER;
import static com.firesafety.common.enums.EquipmentCategoryEnum.HYDRANT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class LocationCoverageServiceTest {
    @Test
    void computesEachCategoryGapIndependentlyAndShowsEmptySlots() {
        var requirements = Map.of(FIRE_EXTINGUISHER, 2, HYDRANT, 1);
        var available = Map.of(FIRE_EXTINGUISHER, 4L);

        assertThat(LocationCoverageService.breakdown(requirements, available)).containsExactly(
                new Coverage("FIRE_EXTINGUISHER", 2, 4, 0), new Coverage("HYDRANT", 1, 0, 1));
    }

    @Test
    void aMissingSnapshotStopsTheConfirmedGapStreak() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        assertThat(LocationCoverageService.gapDays(today, Set.of(today.minusDays(1), today.minusDays(3)))).isEqualTo(2);
        assertThat(LocationCoverageService.gapDays(today, Set.of())).isEqualTo(1);
    }

    @Test
    void rejectsDuplicateAliasesWithoutChangingRequirements() {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var service = new LocationCoverageService(jdbc);

        assertThatThrownBy(() -> service.replaceRequirements(3, List.of(
                new Requirement("FIRE_EXTINGUISHER", 2), new Requirement("灭火器", 2))))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(jdbc);
    }
}

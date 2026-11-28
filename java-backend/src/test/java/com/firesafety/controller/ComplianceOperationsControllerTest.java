package com.firesafety.controller;

import com.firesafety.dto.ComplianceTrendReport;
import com.firesafety.dto.LocationCoverageReport;
import com.firesafety.service.ComplianceTrendService;
import com.firesafety.service.LocationCoverageService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ComplianceOperationsControllerTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);
    private final LocationCoverageService coverage = mock(LocationCoverageService.class);
    private final ComplianceTrendService trends = mock(ComplianceTrendService.class);
    private final MockMvc api = MockMvcBuilders.standaloneSetup(
            new ComplianceOperationsController(coverage, trends)).build();

    @Test
    void servesCoverageForAnEmptyPoint() throws Exception {
        var point = new LocationCoverageReport.Location(7, "A1", "一号楼", null, null, null,
                null, null, 2, 0, 2, 1, List.of());
        when(coverage.report(List.of(7L))).thenReturn(new LocationCoverageReport(TODAY, List.of(), List.of(point)));
        api.perform(get("/api/compliance/coverage").param("locationId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.locations[0].locationId").value(7))
                .andExpect(jsonPath("$.data.locations[0].gapCount").value(2));
    }

    @Test
    void historyCanBeEmptyWhenThereHasBeenNoCapture() throws Exception {
        when(trends.history(7, List.of(7L)))
                .thenReturn(new ComplianceTrendReport(TODAY.minusDays(6), TODAY, List.of()));
        api.perform(get("/api/compliance/trends").param("days", "7"))
                .andExpect(status().isOk());
        api.perform(get("/api/compliance/trends").param("days", "7").param("locationId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.from").value("2026-11-22"))
                .andExpect(jsonPath("$.data.days").isEmpty());
    }
}

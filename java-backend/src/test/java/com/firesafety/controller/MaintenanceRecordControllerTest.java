package com.firesafety.controller;

import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.exception.GlobalExceptionHandler;
import com.firesafety.service.SpatialScopeResolver;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class MaintenanceRecordControllerTest {

    @Test
    void emptyScopeReturnsEmptyPageAndZeroSummaryWithoutQueryingDb() throws Exception {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var resolver = mock(SpatialScopeResolver.class);
        when(resolver.resolve(null, null, null)).thenReturn(new BusinessDataScope(true, List.of()));
        var mvc = MockMvcBuilders.standaloneSetup(new MaintenanceRecordController(jdbc, resolver))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/maintenance-records/page"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));

        mvc.perform(get("/api/maintenance-records/summary"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.recordCount").value(0))
                .andExpect(jsonPath("$.data.totalCost").value(0));

        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void summaryReturnsAggregatedCountAndCost() throws Exception {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var resolver = mock(SpatialScopeResolver.class);
        when(resolver.resolve(1L, null, null)).thenReturn(new BusinessDataScope(true, List.of(10L)));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(new MaintenanceRecordController.MaintenanceSummary(3L, new BigDecimal("1250.50")));

        var mvc = MockMvcBuilders.standaloneSetup(new MaintenanceRecordController(jdbc, resolver))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/maintenance-records/summary").param("regionId", "1"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.recordCount").value(3))
                .andExpect(jsonPath("$.data.totalCost").value(1250.5));
    }
}

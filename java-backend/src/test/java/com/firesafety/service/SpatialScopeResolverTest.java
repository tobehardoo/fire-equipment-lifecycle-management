package com.firesafety.service;

import com.firesafety.auth.BusinessDataScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SpatialScopeResolverTest {

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void setAuthScope(BusinessDataScope scope) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        ServletRequestAttributes attrs = new ServletRequestAttributes(req);
        attrs.setAttribute(BusinessDataScope.class.getName(), scope, RequestAttributes.SCOPE_REQUEST);
        RequestContextHolder.setRequestAttributes(attrs);
    }

    @Test
    void returnsAuthScopeUnchangedWhenNoSpatialFilter() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        SpatialScopeResolver resolver = new SpatialScopeResolver(jdbc);
        setAuthScope(new BusinessDataScope(true, List.of(10L, 20L)));

        assertThat(resolver.resolveLocationIds(null, " ", null)).containsExactly(10L, 20L);
        verifyNoInteractions(jdbc);
    }

    @Test
    void intersectsRegionFilterWithRestrictedAuthScope() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(List.of(20L, 30L));
        SpatialScopeResolver resolver = new SpatialScopeResolver(jdbc);
        setAuthScope(new BusinessDataScope(true, List.of(10L, 20L)));

        assertThat(resolver.resolveLocationIds(1L, "A栋", "1F")).containsExactly(20L);
    }

    @Test
    void returnsEmptyListWhenRegionAndAuthScopeDoNotOverlap() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(List.of(30L, 40L));
        SpatialScopeResolver resolver = new SpatialScopeResolver(jdbc);
        setAuthScope(new BusinessDataScope(true, List.of(10L, 20L)));

        assertThat(resolver.resolveLocationIds(2L, null, null)).isEmpty();
    }

    @Test
    void unrestrictedAuthScopeStillFiltersByRegion() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(List.of(5L, 6L));
        SpatialScopeResolver resolver = new SpatialScopeResolver(jdbc);
        setAuthScope(new BusinessDataScope(false, List.of()));

        assertThat(resolver.resolveLocationIds(1L, null, null)).containsExactly(5L, 6L);
    }
}

package com.firesafety.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.controller.PurchaseController;
import com.firesafety.controller.MobileInspectionController;
import com.firesafety.entity.PurchaseRequest;
import com.firesafety.service.PurchaseFlowService;
import com.firesafety.service.MobileInspectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BusinessAccessTest {
    private final BusinessSessions sessions = mock(BusinessSessions.class);
    private final BusinessAudit audit = mock(BusinessAudit.class);
    private final BusinessScopeDirectory scopes = mock(BusinessScopeDirectory.class);
    private final PurchaseFlowService purchase = mock(PurchaseFlowService.class);
    private final MobileInspectionService mobile = mock(MobileInspectionService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(scopes.authority(any())).thenReturn(BusinessAuthority.EMPTY);
        mvc = MockMvcBuilders.standaloneSetup(new PurchaseController(purchase), new MobileInspectionController(mobile))
                .addInterceptors(new BusinessAccess(sessions, audit, scopes, new ObjectMapper(), "internal-test-key"))
                .build();
    }

    @Test
    void anonymousWriteIsRejected() throws Exception {
        mvc.perform(post("/api/purchase-requests/9/approve")).andExpect(status().isUnauthorized());
        verifyNoInteractions(audit);
        verifyNoInteractions(purchase);
    }

    @Test
    void inspectorCannotApprove() throws Exception {
        when(sessions.resolve("myagent_session=test")).thenReturn(new BusinessActor(13L, "inspector"));
        mvc.perform(post("/api/purchase-requests/9/approve")
                .header("Cookie", "myagent_session=test")).andExpect(status().isForbidden());
        verifyNoInteractions(audit);
        verifyNoInteractions(purchase);
    }

    @Test
    void authenticatedActorOverridesClientInput() throws Exception {
        var actor = new BusinessActor(16L, "safety_officer");
        when(sessions.resolve("myagent_session=test")).thenReturn(actor);
        when(scopes.authority(actor)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("request.approve", false, true, null))));
        when(purchase.approve(9L, 16L)).thenReturn(new PurchaseRequest());
        mvc.perform(post("/api/purchase-requests/9/approve")
                .header("Cookie", "myagent_session=test").param("approverId", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        verify(purchase).approve(9L, 16L);
    }

    @Test
    void trustedMcpCannotWriteWithoutUserSession() throws Exception {
        mvc.perform(post("/api/purchase-requests/9/approve")
                .header("X-Firesafety-Mcp", "internal-test-key")).andExpect(status().isUnauthorized());
        verifyNoInteractions(audit);
    }

    @Test
    void trustedMcpCannotTurnAnExpiredSessionIntoAnAnonymousRead() throws Exception {
        mvc.perform(get("/api/purchase-orders/9/lines")
                .header("X-Firesafety-Mcp", "internal-test-key")
                .header("Cookie", "myagent_session=expired"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(purchase);
    }

    @Test
    void scopePolicyBlocksInternalServiceAndUnboundUserWithoutBusinessIdentity() throws Exception {
        when(scopes.requiresBusinessIdentity()).thenReturn(true);
        when(sessions.resolve("myagent_session=unbound")).thenReturn(new BusinessActor(null, null));
        mvc.perform(get("/api/purchase-orders/9/lines")
                .header("X-Firesafety-Mcp", "internal-test-key")).andExpect(status().isForbidden());
        mvc.perform(get("/api/purchase-orders/9/lines").header("Cookie", "myagent_session=unbound"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(purchase);
    }

    @Test
    void inspectionPhotosRequireBoundIdentityEvenWithoutAnActiveScopePolicy() throws Exception {
        when(sessions.resolve("myagent_session=unbound")).thenReturn(new BusinessActor(null, null));
        mvc.perform(get("/api/mobile-inspection/photos/8/9").header("Cookie", "myagent_session=unbound"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/mobile-inspection/photos/8/9").header("X-Firesafety-Mcp", "internal-test-key"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(mobile);
    }

    @Test
    void mcpWriteRequiresItsPersistedConfirmation() throws Exception {
        var actor = new BusinessActor(16L, "purchaser");
        when(sessions.resolve("myagent_session=test")).thenReturn(actor);
        when(scopes.authority(actor)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("request.convert", false, true, null))));
        mvc.perform(post("/api/purchase-requests/9/convert")
                .header("Cookie", "myagent_session=test")
                .header("X-Firesafety-Mcp", "internal-test-key")
                .header("X-Firesafety-Agent-Tool", "purchase_order_convert")
                .param("supplierId", "3")).andExpect(status().isForbidden());
        verifyNoInteractions(purchase, audit);
    }

    @Test
    void operationReceivesItsOwnBuildingScopeAndSupportsCustomRoles() throws Exception {
        var actor = new BusinessActor(27L, null);
        when(sessions.resolve("myagent_session=custom")).thenReturn(actor);
        when(scopes.authority(actor)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("request.view", false, false, 11L),
                new BusinessAuthority.Grant("request.view", false, false, 22L),
                new BusinessAuthority.Grant("request.approve", false, false, 22L))));
        when(purchase.approve(9L, 27L)).thenAnswer(invocation -> {
            assertThat(BusinessDataScope.current().locationIds()).containsExactly(22L);
            assertThat(BusinessDataScope.current().allowsLocation(11L)).isFalse();
            return new PurchaseRequest();
        });

        mvc.perform(post("/api/purchase-requests/9/approve")
                .header("Cookie", "myagent_session=custom")).andExpect(status().isOk());
        verify(purchase).approve(9L, 27L);
    }

    @Test
    void legacyAdminRoleCannotBypassRevokedEffectivePermission() throws Exception {
        when(sessions.resolve("myagent_session=revoked")).thenReturn(new BusinessActor(1L, "admin"));
        mvc.perform(post("/api/purchase-requests/9/approve")
                .header("Cookie", "myagent_session=revoked")).andExpect(status().isForbidden());
        verifyNoInteractions(purchase, audit);
    }

    @Test
    void untrustedMcpHeaderIsRejectedFailClosed() throws Exception {
        var actor = new BusinessActor(16L, "purchaser");
        when(sessions.resolve("myagent_session=test")).thenReturn(actor);
        when(scopes.authority(actor)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("request.convert", false, true, null))));
        mvc.perform(post("/api/purchase-requests/9/convert")
                .header("Cookie", "myagent_session=test")
                .header("X-Firesafety-Mcp", "wrong-token")
                .header("X-Firesafety-Agent-Tool", "purchase_order_convert")
                .param("supplierId", "3")).andExpect(status().isForbidden());
        verifyNoInteractions(purchase, audit);
    }
}

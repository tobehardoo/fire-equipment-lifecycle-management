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
        when(sessions.resolve("myagent_session=test")).thenReturn(new BusinessActor(16L, "safety_officer"));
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
        when(sessions.resolve("myagent_session=test")).thenReturn(new BusinessActor(16L, "purchaser"));
        mvc.perform(post("/api/purchase-requests/9/convert")
                .header("Cookie", "myagent_session=test")
                .header("X-Firesafety-Mcp", "internal-test-key")
                .header("X-Firesafety-Agent-Tool", "purchase_order_convert")
                .param("supplierId", "3")).andExpect(status().isForbidden());
        verifyNoInteractions(purchase, audit);
    }
}

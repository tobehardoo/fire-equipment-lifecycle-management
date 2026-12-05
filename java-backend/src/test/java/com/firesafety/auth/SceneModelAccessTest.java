package com.firesafety.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.controller.SceneModelAssetController;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.service.SceneModelAssetService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SceneModelAccessTest {
    private final BusinessSessions sessions = mock(BusinessSessions.class);
    private final BusinessAudit audit = mock(BusinessAudit.class);
    private final BusinessScopeDirectory scopes = mock(BusinessScopeDirectory.class);
    private final SceneModelAssetService assets = mock(SceneModelAssetService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new SceneModelAssetController(assets))
                .addInterceptors(new BusinessAccess(sessions, audit, scopes, new ObjectMapper(), "test-mcp-key"))
                .build();
    }

    @Test
    void anonymousAndBusinessOnlyAccountsCannotReadPrivateGlb() throws Exception {
        mvc.perform(get("/api/scene-models/1/file")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/scene-models/1/archive")).andExpect(status().isUnauthorized());
        BusinessActor viewer = new BusinessActor(7L, "inspector");
        when(sessions.resolve("session=viewer")).thenReturn(viewer);
        when(scopes.authority(viewer)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("equipment.view", false, true, null))));
        mvc.perform(get("/api/scene-models/1/file").header("Cookie", "session=viewer"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/scene-models/1/archive").header("Cookie", "session=viewer"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(assets);
    }

    @Test
    void permittedManagerReceivesPrivateBinaryWithNoStoreHeaders() throws Exception {
        BusinessActor manager = new BusinessActor(3L, "admin");
        when(sessions.resolve("session=manager")).thenReturn(manager);
        when(scopes.authority(manager)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("lobby.model.manage", true, true, null))));
        when(assets.content(9L)).thenReturn(new byte[]{'g', 'l', 'T', 'F'});
        mvc.perform(get("/api/scene-models/9/file").header("Cookie", "session=manager"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        when(assets.content(10L)).thenThrow(new BusinessException(ResultCode.NOT_FOUND));
        mvc.perform(get("/api/scene-models/10/file").header("Cookie", "session=manager"))
                .andExpect(status().isNotFound());
    }
}

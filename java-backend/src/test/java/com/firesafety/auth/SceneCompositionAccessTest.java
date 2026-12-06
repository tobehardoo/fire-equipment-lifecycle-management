package com.firesafety.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.controller.SceneCompositionController;
import com.firesafety.service.SceneCompositionService;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SceneCompositionAccessTest {
    private final BusinessSessions sessions = mock(BusinessSessions.class);
    private final BusinessAudit audit = mock(BusinessAudit.class);
    private final BusinessScopeDirectory scopes = mock(BusinessScopeDirectory.class);
    private final SceneCompositionService scenes = mock(SceneCompositionService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new SceneCompositionController(scenes))
                .addInterceptors(new BusinessAccess(sessions, audit, scopes, new ObjectMapper(), "test-mcp-key"))
                .build();
    }

    @Test
    void draftAndPublishRemainPrivateToPlatformManagers() throws Exception {
        mvc.perform(get("/api/scene-composition/draft")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/scene-composition/buildings")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/scene-composition/publish").contentType("application/json")
                .content("{\"revision\":0}")).andExpect(status().isUnauthorized());
        BusinessActor viewer = new BusinessActor(7L, "inspector");
        when(sessions.resolve("session=viewer")).thenReturn(viewer);
        when(scopes.authority(viewer)).thenReturn(BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("equipment.view", false, true, null))));
        mvc.perform(get("/api/scene-composition/draft").header("Cookie", "session=viewer"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/scene-composition/publish").header("Cookie", "session=viewer")
                .contentType("application/json").content("{\"revision\":0}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(scenes);
    }
}

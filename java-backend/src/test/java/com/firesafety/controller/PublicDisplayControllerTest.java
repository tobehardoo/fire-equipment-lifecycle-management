package com.firesafety.controller;

import com.firesafety.service.PublicDisplayService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PublicDisplayControllerTest {
    @Test
    void sampleEndpointsStayClosedUntilExplicitlyEnabled() throws Exception {
        var service = mock(PublicDisplayService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new PublicDisplayController(service,
                org.mockito.Mockito.mock(com.firesafety.service.SceneCompositionService.class), false)).build();
        mvc.perform(get("/api/public-display/scene")).andExpect(status().isNotFound());
        mvc.perform(get("/api/public-display/metrics")).andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }
}

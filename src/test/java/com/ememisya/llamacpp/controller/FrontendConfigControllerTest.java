package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.service.ChatTurnService;
import com.ememisya.llamacpp.service.ChatTurnWorkers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies that deployment settings are exposed to the browser at runtime. */
@WebMvcTest(value = FrontendConfigController.class, properties = {
    "frontend.api-base-url=https://api.example.test/v1/",
    "frontend.api-timeout=0",
    "llama.max-speech-contexts=12"
})
@Import({ChatTurnWorkers.class, com.ememisya.llamacpp.session.MockWorkspaceScope.class})
class FrontendConfigControllerTest {

    /** HTTP test client. */
    @Autowired
    private MockMvc mvc;

    /** Instance identity shared with the chat endpoints. */
    @Autowired
    private ChatTurnService turns;

    /** @throws Exception if the config request fails */
    @Test
    void returnsUncachedDeploymentSettings() throws Exception {
        final var result = mvc.perform(get("/v1/application-settings"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.apiBaseUrl").value("https://api.example.test/v1/"))
                .andExpect(jsonPath("$.apiTimeout").value(0))
                .andExpect(jsonPath("$.maxSpeechContexts").value(12))
                .andExpect(jsonPath("$.serverId").isString()).andReturn();
        assertNotNull(result.getRequest().getSession(false));
    }

    /** Invalid limits are rejected before being advertised to browsers. */
    @Test
    void rejectsANegativeSpeechContextLimit() {
        assertThrows(IllegalArgumentException.class, () -> new FrontendConfigController("/v1/", 0, -1, turns));
    }
}

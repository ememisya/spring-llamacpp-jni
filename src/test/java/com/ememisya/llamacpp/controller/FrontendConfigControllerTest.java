package com.ememisya.llamacpp.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies that deployment settings are exposed to the browser at runtime. */
@WebMvcTest(value = FrontendConfigController.class, properties = {
    "frontend.api-base-url=https://api.example.test/v1/",
    "frontend.api-timeout=0"
})
class FrontendConfigControllerTest {

    /** HTTP test client. */
    @Autowired
    private MockMvc mvc;

    /** @throws Exception if the config request fails */
    @Test
    void returnsUncachedDeploymentSettings() throws Exception {
        mvc.perform(get("/v1/frontend-config"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.apiBaseUrl").value("https://api.example.test/v1/"))
                .andExpect(jsonPath("$.apiTimeout").value(0));
    }
}

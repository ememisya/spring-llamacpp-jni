package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.FrontendConfig;
import com.ememisya.llamacpp.service.ChatTurnService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes the public API connection settings used when the frontend starts. */
@RestController
public class FrontendConfigController {

    /** Effective frontend settings for this deployment. */
    private final FrontendConfig config;

    /**
     * Reads frontend connection settings from Spring configuration.
     *
     * @param apiBaseUrl public URL or path for API requests
     * @param apiTimeout timeout in milliseconds, or zero to disable it
     * @param maxSpeechContexts server speech context ceiling, or zero when there is no deployment ceiling
     * @param turns active chat turn cache
     */
    public FrontendConfigController(@Value("${frontend.api-base-url:/v1/}") final String apiBaseUrl,
            @Value("${frontend.api-timeout:3000000}") final int apiTimeout,
            @Value("${llama.max-speech-contexts:0}") final int maxSpeechContexts, final ChatTurnService turns) {
        if (apiBaseUrl.isBlank() || apiTimeout < 0) {
            throw new IllegalArgumentException("Set a frontend API URL and a nonnegative timeout");
        }
        if (maxSpeechContexts < 0) {
            throw new IllegalArgumentException("The server speech context limit must be nonnegative");
        }
        config = new FrontendConfig(apiBaseUrl.strip(), apiTimeout, turns.getServerId(), maxSpeechContexts);
    }

    /** @return the browser's connection settings for this page load */
    @GetMapping("/v1/application-settings")
    public ResponseEntity<FrontendConfig> getFrontendConfig() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(config);
    }
}

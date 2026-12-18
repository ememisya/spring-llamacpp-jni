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
public class FrontendConfigController extends AbstractApplicationController {

    /** Public API path configured for this deployment. */
    private final String apiBaseUrl;

    /** Browser request timeout in milliseconds. */
    private final int apiTimeout;

    /** Server-wide speech context ceiling. */
    private final int maxSpeechContexts;

    /** Resolves the requesting browser's turn cache at bootstrap. */
    private final ChatTurnService turns;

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
        this.apiBaseUrl = apiBaseUrl.strip();
        this.apiTimeout = apiTimeout;
        this.maxSpeechContexts = maxSpeechContexts;
        this.turns = turns;
    }

    /**
     * Starts the browser session with the current backend identity and request limits.
     *
     * @return the browser's connection settings for this page load
     */
    @GetMapping("/v1/application-settings")
    public ResponseEntity<FrontendConfig> getFrontendConfig() {
        // Establish the session before the browser can disconnect from a long inference request.
        final var config = new FrontendConfig(apiBaseUrl, apiTimeout, turns.getServerId(), maxSpeechContexts);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(config);
    }
}

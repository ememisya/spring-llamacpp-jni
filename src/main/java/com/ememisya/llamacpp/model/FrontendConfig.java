package com.ememisya.llamacpp.model;

import java.util.UUID;

/**
 * Public connection settings for the frontend.
 *
 * @param apiBaseUrl public API base URL or path
 * @param apiTimeout request timeout in milliseconds
 * @param serverId application instance that owns active chat turns
 * @param maxSpeechContexts server speech context ceiling, or zero when there is no deployment ceiling
 */
public record FrontendConfig(String apiBaseUrl, int apiTimeout, UUID serverId, int maxSpeechContexts) {
}

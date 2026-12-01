package com.ememisya.llamacpp.model;

/**
 * Public connection settings for the frontend.
 *
 * @param apiBaseUrl public API base URL or path
 * @param apiTimeout request timeout in milliseconds
 */
public record FrontendConfig(String apiBaseUrl, int apiTimeout) {
}

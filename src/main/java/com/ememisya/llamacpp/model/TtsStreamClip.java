package com.ememisya.llamacpp.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * @param text text to speak
 * @param embeddingIndex index into the shared matrices, or null for the model's default voice
 */
public record TtsStreamClip(String text, @JsonInclude(JsonInclude.Include.NON_NULL) Integer embeddingIndex) {
}

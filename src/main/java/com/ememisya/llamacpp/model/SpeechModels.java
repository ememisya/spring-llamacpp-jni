package com.ememisya.llamacpp.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * Registered models sharing memory during a speech pipeline stage.
 *
 * @param bertModelId GoEmotions encoder ID, if needed
 * @param t5ModelId T5 encoder ID, if needed
 * @param ttsModelId Parler model ID, if needed
 */
public record SpeechModels(
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Long bertModelId,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Long t5ModelId,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Long ttsModelId) {
}

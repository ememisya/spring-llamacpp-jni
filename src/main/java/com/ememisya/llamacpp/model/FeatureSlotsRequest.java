package com.ememisya.llamacpp.model;

/**
 * The active model for each optional stage of speech generation.
 *
 * @param bertModelId GoEmotions encoder ID, or null to skip classification
 * @param t5ModelId T5 encoder ID, or null to skip external conditioning
 * @param ttsModelId Parler model ID, or null for text-only chat
 */
public record FeatureSlotsRequest(Long bertModelId, Long t5ModelId, Long ttsModelId) {
}

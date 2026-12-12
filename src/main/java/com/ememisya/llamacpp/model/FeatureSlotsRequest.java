package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.FeatureLoadOrder;
import com.ememisya.llamacpp.domain.SpeechScope;
import com.ememisya.llamacpp.patch.Patchable;
import org.jspecify.annotations.Nullable;

/**
 * The active model for each optional stage of speech generation.
 *
 * @param bertModelId GoEmotions encoder ID, or null to skip classification
 * @param t5ModelId T5 encoder ID, or null to skip external conditioning
 * @param ttsModelId Parler model ID, or null for text-only chat
 * @param encoderScope scope of GoEmotion classification
 * @param ttsScope scope of T5 voice conditioning and Parler synthesis
 * @param loadOrder model residency policy
 * @param summaryModelId optional summary model ID
 */
public record FeatureSlotsRequest(@Patchable @Nullable Long bertModelId, @Patchable @Nullable Long t5ModelId,
        @Patchable @Nullable Long ttsModelId, @Patchable SpeechScope encoderScope, @Patchable SpeechScope ttsScope,
        @Patchable FeatureLoadOrder loadOrder,
        @Patchable @Nullable Long summaryModelId) {

}

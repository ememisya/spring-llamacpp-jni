package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.FeatureLoadOrder;
import com.ememisya.llamacpp.domain.SpeechScope;
import com.ememisya.llamacpp.patch.Patchable;
import org.jspecify.annotations.Nullable;

/**
 * The active model for each optional stage of inference.
 *
 * @param bertModelId GoEmotions encoder ID, or null to skip classification
 * @param t5ModelId T5 encoder ID, or null to skip external conditioning
 * @param ttsModelId speech model ID, or null for text-only chat
 * @param pocketTtsProjectorId Pocket TTS audio projector ID
 * @param qwen3TtsProjectorId Qwen3-TTS audio projector ID
 * @param encoderScope scope of GoEmotion classification
 * @param ttsScope scope of speech synthesis and optional T5 conditioning
 * @param loadOrder model residency policy
 * @param summaryModelId optional summary model ID
 * @param scenePromptModelId optional chat model for Draw Scene
 * @param fluxEncoderId Qwen3-VL image text encoder ID
 * @param fluxModelId FLUX transformer ID
 * @param fluxVaeId FLUX autoencoder ID
 * @param fluxClipId CLIP-L text encoder ID
 * @param fluxT5Id T5-XXL text encoder ID
 * @param fluxMistralId Mistral Small 3.2 text encoder ID
 * @param fluxQwenId Qwen3 text encoder ID
 * @param flux1VaeId FLUX.1 autoencoder ID
 * @param fluxPupId FLUX prompt upsampler ID
 * @param fluxLoraId FLUX LoRA adapter ID
 */
public record FeatureSlotsRequest(@Patchable @Nullable Long bertModelId, @Patchable @Nullable Long t5ModelId,
        @Patchable @Nullable Long ttsModelId,
        @Patchable @Nullable Long pocketTtsProjectorId,
        @Patchable @Nullable Long qwen3TtsProjectorId,
        @Patchable SpeechScope encoderScope, @Patchable SpeechScope ttsScope,
        @Patchable FeatureLoadOrder loadOrder,
        @Patchable @Nullable Long summaryModelId, @Patchable @Nullable Long scenePromptModelId,
        @Patchable @Nullable Long fluxEncoderId,
        @Patchable @Nullable Long fluxModelId, @Patchable @Nullable Long fluxVaeId,
        @Patchable @Nullable Long fluxClipId,
        @Patchable @Nullable Long fluxT5Id,
        @Patchable @Nullable Long fluxMistralId,
        @Patchable @Nullable Long fluxQwenId,
        @Patchable @Nullable Long flux1VaeId,
        @Patchable @Nullable Long fluxPupId,
        @Patchable @Nullable Long fluxLoraId) {

}

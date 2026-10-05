package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ModelPurpose;
import java.util.List;

/**
 * Model registration with the catalog identity applicable to this response.
 *
 * @param id registration ID
 * @param label display label
 * @param path GGUF path
 * @param gpuLayers GPU offload setting
 * @param purpose registration role
 * @param ttsDescriptionRules saved Parler descriptions in priority order
 */
public record ModelRegistration(Long id, String label, String path, int gpuLayers, ModelPurpose purpose,
        List<TtsDescriptionRuleSettings> ttsDescriptionRules) {
}

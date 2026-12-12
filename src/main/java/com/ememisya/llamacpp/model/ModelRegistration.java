package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.SummaryParams;
import com.ememisya.llamacpp.domain.TtsParams;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Model registration with the catalog identity applicable to this response.
 *
 * @param id registration ID
 * @param label display label
 * @param path GGUF path
 * @param gpuLayers GPU offload setting
 * @param purpose registration role
 * @param ttsDescriptionRules saved Parler descriptions in priority order
 * @param summaryParams saved summary settings, where applicable
 * @param ttsParams saved speech settings, where applicable
 */
public record ModelRegistration(Long id, String label, String path, int gpuLayers, ModelPurpose purpose,
        List<TtsDescriptionRuleSettings> ttsDescriptionRules,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable SummaryParams summaryParams,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable TtsParams ttsParams) {
}

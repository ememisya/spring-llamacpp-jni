package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Generation details that remain unchanged when a summary or its model settings are edited.
 *
 * @param modelId original summary registration
 * @param model display name at generation time
 * @param batchPercent configured share of chat context to summarize
 * @param contextPercent measured share of chat context included in this summary, when available
 */
@Embeddable
public record SummaryDetails(@Column(name = "summary_model_id") Long modelId, String model,
        Integer batchPercent, @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Double contextPercent) {

    /** Validates details supplied with a saved transcript. */
    public SummaryDetails {
        if (modelId == null || modelId <= 0 || model == null || model.isBlank() || model.length() > 255
                || batchPercent == null || batchPercent < 1 || batchPercent > 100
                || contextPercent != null && (!Double.isFinite(contextPercent) || contextPercent < 0)) {
            throw new IllegalArgumentException("Invalid summary generation details");
        }
    }

    /**
     * Reconnects a saved summary to the working registration created by a restore.
     *
     * @param restoredIds original and restored registration IDs
     * @return the details with the restored registration ID
     */
    public SummaryDetails restoreModel(final Map<Long, Long> restoredIds) {
        return new SummaryDetails(restoredIds.getOrDefault(modelId, modelId), model, batchPercent, contextPercent);
    }
}

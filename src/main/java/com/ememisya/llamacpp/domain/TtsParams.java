package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Embeddable;
import org.jspecify.annotations.Nullable;

/**
 * Speech generation options owned by a TTS model.
 *
 * @param concurrentContexts maximum number of clips generating at once
 * @param streamGeneration whether to decode audio in codec chunks
 * @param playSteps decoder steps between chunks, or null for the default
 * @param stride overlap in PCM samples, or null for automatic overlap
 * @param repeatPenalty repetition penalty for Parler codebook tokens
 * @param gpuMemoryBudgetMiB total device memory target, or null for fixed concurrency
 */
@Embeddable
public record TtsParams(@Patchable int concurrentContexts, @Patchable boolean streamGeneration,
        @Patchable @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Integer playSteps,
        @Patchable @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Integer stride,
        @Patchable float repeatPenalty,
        @Patchable @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Integer gpuMemoryBudgetMiB) {

    /** Defaults for a new speech registration or an omitted request profile. */
    public static final TtsParams DEFAULTS = new TtsParams(2, false, null, null, 1.0f, null);

    /** Validates decoder, memory, and admission options. */
    public TtsParams {
        if (concurrentContexts < 1 || (playSteps != null && playSteps < 1)
                || (stride != null && stride < 0) || (gpuMemoryBudgetMiB != null && gpuMemoryBudgetMiB < 1)
                || !Float.isFinite(repeatPenalty) || repeatPenalty < 1.0f) {
            throw new IllegalArgumentException("Invalid speech generation parameters");
        }
    }
}

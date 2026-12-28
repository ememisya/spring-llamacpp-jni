package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** Speech settings shared by model registrations. */
@Entity
@Table(name = "tts_params")
@Immutable
public class TtsParams extends SharedEntity {

    /** Maximum number of clips generating at once. */
    @Patchable
    private int concurrentContexts;

    /** Whether to decode audio in codec chunks. */
    @Patchable
    private boolean streamGeneration;

    /** Decoder steps between chunks, or null for the default. */
    @Patchable
    private Integer playSteps;

    /** Overlap in PCM samples, or null for automatic overlap. */
    @Patchable
    private Integer stride;

    /** Repetition penalty for Parler codebook tokens. */
    @Patchable
    private float repeatPenalty;

    /** Total device memory target, or null for fixed concurrency. */
    @Patchable
    private Integer gpuMemoryBudgetMiB;

    /** @return a new profile with the default settings */
    public static TtsParams defaults() {
        return new TtsParams(2, false, null, null, 1.0f, null);
    }

    /** @return a new projected speech profile with the default settings */
    public static TtsParams projectedDefaults() {
        return new TtsParams(1, false, null, null, 1.0f, null);
    }

    /** @return shared clip options without delayed-codebook settings */
    public TtsParams withoutCodebookSettings() {
        if (playSteps == null && stride == null && repeatPenalty == 1.0f) {
            return this;
        }
        return new TtsParams(concurrentContexts, streamGeneration, null, null, 1.0f, gpuMemoryBudgetMiB);
    }

    /** Constructor for JPA. */
    protected TtsParams() {
    }

    /**
     * @param concurrentContexts maximum number of clips generating at once
     * @param streamGeneration whether to decode audio in codec chunks
     * @param playSteps decoder steps between chunks, or null for the default
     * @param stride overlap in PCM samples, or null for automatic overlap
     * @param repeatPenalty repetition penalty for Parler codebook tokens
     * @param gpuMemoryBudgetMiB total device memory target, or null for fixed concurrency
     */
    @JsonCreator
    public TtsParams(
            @JsonProperty("concurrentContexts") final int concurrentContexts,
            @JsonProperty("streamGeneration") final boolean streamGeneration,
            @JsonProperty("playSteps") final Integer playSteps,
            @JsonProperty("stride") final Integer stride,
            @JsonProperty("repeatPenalty") final float repeatPenalty,
            @JsonProperty("gpuMemoryBudgetMiB") final Integer gpuMemoryBudgetMiB) {
        if (concurrentContexts < 1 || (playSteps != null && playSteps < 1)
                || (stride != null && stride < 0) || (gpuMemoryBudgetMiB != null && gpuMemoryBudgetMiB < 1)
                || !Float.isFinite(repeatPenalty) || repeatPenalty < 1.0f) {
            throw new IllegalArgumentException("Invalid speech generation parameters");
        }
        this.concurrentContexts = concurrentContexts;
        this.streamGeneration = streamGeneration;
        this.playSteps = playSteps;
        this.stride = stride;
        this.repeatPenalty = repeatPenalty;
        this.gpuMemoryBudgetMiB = gpuMemoryBudgetMiB;
    }

    /** @return maximum number of clips generating at once */
    @JsonProperty("concurrentContexts")
    public int concurrentContexts() {
        return concurrentContexts;
    }

    /** @return whether to decode audio in codec chunks */
    @JsonProperty("streamGeneration")
    public boolean streamGeneration() {
        return streamGeneration;
    }

    /** @return decoder steps between chunks, or null for the default */
    @JsonProperty("playSteps")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer playSteps() {
        return playSteps;
    }

    /** @return overlap in PCM samples, or null for automatic overlap */
    @JsonProperty("stride")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer stride() {
        return stride;
    }

    /** @return repetition penalty for Parler codebook tokens */
    @JsonProperty("repeatPenalty")
    public float repeatPenalty() {
        return repeatPenalty;
    }

    /** @return total device memory target, or null for fixed concurrency */
    @JsonProperty("gpuMemoryBudgetMiB")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer gpuMemoryBudgetMiB() {
        return gpuMemoryBudgetMiB;
    }
}

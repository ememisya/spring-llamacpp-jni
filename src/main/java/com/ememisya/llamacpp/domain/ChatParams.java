package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Positive;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

import static com.ememisya.llamacpp.model.patch.PatchOperationType.ADD;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.REMOVE;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.REPLACE;

/**
 * Entity representing all chat parameters passed into the llama.cpp JNI bridge.
 *
 * <p>
 * This includes:
 * <ul>
 * <li>Context and batch configuration</li>
 * <li>Sampler configuration (temperature, penalties, DRY, RNG seed, etc.)</li>
 * </ul>
 *
 * <p>
 * This entity is stored relationally instead of as a JSON CLOB, allowing full
 * queryability and normalization of sampler data.
 */
@Entity
@Table(name = "chat_params")
public class ChatParams {

    /**
     * Primary key for this entity.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Model entry these parameters were configured for.
     */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    private ModelEntry modelEntry;

    /**
     * The raw text content of the scratch pad.
     */
    @Lob
    @Column(nullable = false)
    @Patchable
    private String scratchPad = "";

    /** System prompt saved as a model default. */
    @Lob
    @Patchable(ops = {REPLACE, REMOVE, ADD})
    private String systemMessage;

    /** Number of Parler clips that may generate simultaneously. */
    @Column(nullable = false, columnDefinition = "integer default 2")
    @Patchable
    private int concurrentContexts = 2;

    /** Whether to generate speech using Parler codec chunks. */
    @Patchable
    private Boolean streamGeneration;

    /** Decoder steps between codec chunks. */
    @Patchable
    private Integer playSteps;

    /** Codec overlap in PCM samples, or null for automatic overlap. */
    @Patchable
    private Integer stride;

    /** Repetition penalty for Parler codebook tokens. */
    @Column(nullable = false, columnDefinition = "real default 1")
    @Patchable
    private float ttsRepeatPenalty = 1.0f;

    /** Optional target for total CUDA device usage, in MiB. */
    @Patchable
    private Integer gpuMemoryBudgetMiB;

    /**
     * Llama.cpp context size (n_ctx).
     */
    @Column(nullable = false)
    @Patchable
    @Positive
    private int contextSize = 18432;

    /**
     * Llama.cpp batch size (n_batch).
     */
    @Column(nullable = false)
    @Patchable
    private int batchSize = 4096;

    /**
     * Llama.cpp micro-batch size (n_ubatch).
     */
    @Column(nullable = false)
    @Patchable
    private int uBatchSize = 512;

    /**
     * Llama.cpp max token generation limit.
     */
    @Column(nullable = false)
    @Patchable
    private int maxTokens = 512;

    /**
     * Llama.cpp soft limit which encourages the prompt to provide EOG
     * incrementally.
     */
    @Column(nullable = false)
    @Patchable
    private int softLimit = 340;

    /**
     * Llama.cpp soft limit which encourages the prompt to provide EOG
     * incrementally.
     */
    @Column(nullable = false)
    @Patchable
    private float softLimitPenalty = 5.0f;

    /**
     * Temperature for sampling (higher = more random).
     */
    @Patchable
    private float temperature = 0.8023f;

    /**
     * Minimum probability threshold for min-p sampling.
     */
    @Patchable
    private float minP = 0.05f;

    /**
     * Number of highest-probability candidates retained by top-k sampling.
     */
    @Column(nullable = false, columnDefinition = "integer default 50")
    @Patchable
    private int topK = 50;

    /**
     * Text phrases whose constituent tokens receive a negative logit bias.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "chat_params_banned_phrases",
            joinColumns = @JoinColumn(name = "chat_params_id"))
    @OrderColumn(name = "phrase_order")
    @Column(name = "phrase", nullable = false)
    @Patchable(elements = {ADD, REMOVE, REPLACE})
    private List<String> bannedPhrases = new ArrayList<>();

    /**
     * Repetition penalty strength.
     */
    @Patchable
    private float repeatPenalty = 1.0543f;

    /**
     * Frequency penalty strength.
     */
    @Patchable
    private float freqPenalty = 0.05f;

    /**
     * Dynamic temperature scaling factor.
     */
    @Patchable
    private float dynamicTemperature = 0.1465f;

    /**
     * Presence penalty strength.
     */
    @Patchable
    private float presencePenalty = 0.023f;

    /**
     * Number of recent tokens considered for penalties.
     */
    @Patchable
    private int penaltyLastN = 64;

    /**
     * DRY sampler multiplier.
     */
    @Patchable
    private float dryMultiplier = 0.523f;

    /**
     * DRY sampler base value.
     */
    @Patchable
    private float dryBase = 1.75f;

    /**
     * DRY sampler allowed length.
     */
    @Patchable
    private int dryAllowedLength = 2;

    /**
     * DRY sampler penalty window.
     */
    @Patchable
    private int dryPenaltyLastN = 512;

    /**
     * RNG seed for deterministic sampling.
     */
    @Patchable
    private int rngSeed = 42;

    /**
     * Default constructor.
     */
    public ChatParams() {
    }

    /**
     * Copies generation settings for a snapshot with its own database identity.
     *
     * @param source settings to copy
     */
    public ChatParams(final ChatParams source) {
        applySettings(source);
    }

    /** @param source updated settings to copy while retaining this profile's identity */
    public void applySettings(final ChatParams source) {
        scratchPad = source.getScratchPad();
        systemMessage = source.getSystemMessage();
        concurrentContexts = source.getConcurrentContexts();
        streamGeneration = source.getStreamGeneration();
        playSteps = source.getPlaySteps();
        stride = source.getStride();
        ttsRepeatPenalty = source.getTtsRepeatPenalty();
        gpuMemoryBudgetMiB = source.getGpuMemoryBudgetMiB();
        contextSize = source.getContextSize();
        batchSize = source.getBatchSize();
        uBatchSize = source.getuBatchSize();
        maxTokens = source.getMaxTokens();
        softLimit = source.getSoftLimit();
        softLimitPenalty = source.getSoftLimitPenalty();
        temperature = source.getTemperature();
        minP = source.getMinP();
        topK = source.getTopK();
        bannedPhrases = new ArrayList<>(source.getBannedPhrases());
        repeatPenalty = source.getRepeatPenalty();
        freqPenalty = source.getFreqPenalty();
        dynamicTemperature = source.getDynamicTemperature();
        presencePenalty = source.getPresencePenalty();
        penaltyLastN = source.getPenaltyLastN();
        dryMultiplier = source.getDryMultiplier();
        dryBase = source.getDryBase();
        dryAllowedLength = source.getDryAllowedLength();
        dryPenaltyLastN = source.getDryPenaltyLastN();
        rngSeed = source.getRngSeed();
    }

    /**
     * Returns the database identifier.
     *
     * @return entity identifier
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Long getId() {
        return id;
    }

    /**
     * Returns the associated model's identifier.
     *
     * @return model ID, or null for a state saved without a model
     */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Long getModelEntryId() {
        return modelEntry == null ? null : modelEntry.getId();
    }

    /**
     * Associates these settings with a registered model.
     *
     * @param modelEntry model entry
     */
    public void setModelEntry(final ModelEntry modelEntry) {
        this.modelEntry = modelEntry;
    }

    /** @return the model's system prompt, if supplied */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable String getSystemMessage() {
        return systemMessage;
    }

    /** @param systemMessage system prompt for this model */
    public void setSystemMessage(final String systemMessage) {
        this.systemMessage = systemMessage;
    }

    /** @return the number of Parler clips that may generate simultaneously */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public int getConcurrentContexts() {
        return concurrentContexts;
    }

    /** @param concurrentContexts number of Parler clips that may generate simultaneously */
    public void setConcurrentContexts(final int concurrentContexts) {
        if (concurrentContexts < 1) {
            throw new IllegalArgumentException("Concurrent contexts must be positive");
        }
        this.concurrentContexts = concurrentContexts;
    }

    /** @return whether to assemble the reply's audio on the server */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public boolean getStreamGeneration() {
        return Boolean.TRUE.equals(streamGeneration);
    }

    /** @param enabled whether to assemble the reply's audio on the server */
    public void setStreamGeneration(final Boolean enabled) {
        streamGeneration = enabled;
    }

    /** @return steps between codec chunks, or null for the default */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer getPlaySteps() {
        return playSteps;
    }

    /** @param steps positive decoder steps between chunks */
    public void setPlaySteps(final Integer steps) {
        if (steps != null && steps < 1) {
            throw new IllegalArgumentException("Parler play_steps must be a positive integer");
        }
        playSteps = steps;
    }

    /** @return overlap in PCM samples, or null for automatic overlap */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer getStride() {
        return stride;
    }

    /** @param samples number of PCM samples held at a boundary */
    public void setStride(final Integer samples) {
        if (samples != null && samples < 0) {
            throw new IllegalArgumentException("Parler stride must be a nonnegative integer");
        }
        stride = samples;
    }

    /** @return repetition penalty applied to recent Parler codebook tokens */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public float getTtsRepeatPenalty() {
        return ttsRepeatPenalty;
    }

    /** @param penalty repetition penalty, where 1 disables penalization */
    public void setTtsRepeatPenalty(final float penalty) {
        if (!Float.isFinite(penalty) || penalty < 1.0f) {
            throw new IllegalArgumentException("Parler repetition penalty must be finite and at least 1");
        }
        ttsRepeatPenalty = penalty;
    }

    /** @return target CUDA memory usage in MiB, or null when automatic sizing is off */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer getGpuMemoryBudgetMiB() {
        return gpuMemoryBudgetMiB;
    }

    /** @param budget optional positive CUDA memory target in MiB */
    public void setGpuMemoryBudgetMiB(final Integer budget) {
        if (budget != null && budget < 1) {
            throw new IllegalArgumentException("GPU memory target must be positive");
        }
        gpuMemoryBudgetMiB = budget;
    }

    /**
     * Returns the llama.cpp context size (n_ctx).
     *
     * @return context size
     */
    public int getContextSize() {
        return contextSize;
    }

    /**
     * Returns the scratch pad contents.
     *
     * @return scratch pad contents
     */
    public String getScratchPad() {
        return scratchPad;
    }

    /**
     * Sets the scratchPad contents.
     *
     * @param scratchPad contents of the scratch pad
     */
    public void setScratchPad(final String scratchPad) {
        this.scratchPad = scratchPad == null ? "" : scratchPad;
    }

    /**
     * Sets the llama.cpp context size (n_ctx).
     *
     * @param contextSize number of tokens the model can hold
     */
    public void setContextSize(final int contextSize) {
        this.contextSize = contextSize;
    }

    /**
     * Returns the llama.cpp batch size (n_batch).
     *
     * @return batch size
     */
    public int getBatchSize() {
        return batchSize;
    }

    /**
     * Sets the llama.cpp batch size (n_batch).
     *
     * @param batchSize number of tokens processed per batch
     */
    public void setBatchSize(final int batchSize) {
        this.batchSize = batchSize;
    }

    /**
     * Returns the llama.cpp micro-batch size (n_ubatch).
     *
     * @return micro-batch size
     */
    public int getuBatchSize() {
        return uBatchSize;
    }

    /**
     * Sets the llama.cpp micro-batch size (n_ubatch).
     *
     * @param uBatchSize micro-batch size
     */
    public void setuBatchSize(final int uBatchSize) {
        this.uBatchSize = uBatchSize;
    }

    /**
     * Returns the sampling temperature.
     *
     * @return temperature value
     */
    public float getTemperature() {
        return temperature;
    }

    /**
     * Sets the id.
     *
     * @param id entity id
     */
    public void setId(final Long id) {
        this.id = id;
    }

    /**
     * Sets the sampling temperature.
     *
     * @param temperature randomness factor
     */
    public void setTemperature(final float temperature) {
        this.temperature = temperature;
    }

    /**
     * Returns the min-p threshold.
     *
     * @return min-p value
     */
    public float getMinP() {
        return minP;
    }

    /**
     * Sets the min-p threshold for sampling.
     *
     * @param minP minimum probability threshold
     */
    public void setMinP(final float minP) {
        this.minP = minP;
    }

    /**
     * Returns the top-k sampling limit.
     *
     * @return number of candidate tokens retained
     */
    public int getTopK() {
        return topK > 0 ? topK : 50;
    }

    /**
     * Sets the top-k sampling limit.
     *
     * @param topK number of candidate tokens retained
     */
    public void setTopK(final int topK) {
        this.topK = Math.max(1, topK);
    }

    /**
     * Returns phrases excluded by the logit-bias sampler.
     *
     * @return phrases whose tokens are discouraged during generation
     */
    public List<String> getBannedPhrases() {
        return bannedPhrases;
    }

    /**
     * Sets phrases excluded by the logit-bias sampler.
     *
     * @param bannedPhrases phrases whose tokens are discouraged during generation
     */
    public void setBannedPhrases(final List<String> bannedPhrases) {
        this.bannedPhrases = bannedPhrases == null
                ? new ArrayList<>()
                : bannedPhrases.stream()
                        .filter(phrase -> phrase != null && !phrase.isBlank())
                        .map(String::trim)
                        .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /**
     * Returns the repetition penalty strength.
     *
     * @return repetition penalty
     */
    public float getRepeatPenalty() {
        return repeatPenalty;
    }

    /**
     * Sets the repetition penalty strength.
     *
     * @param repeatPenalty penalty value
     */
    public void setRepeatPenalty(final float repeatPenalty) {
        this.repeatPenalty = repeatPenalty;
    }

    /**
     * Returns the frequency penalty strength.
     *
     * @return freqPenalty
     */
    public float getFreqPenalty() {
        return freqPenalty;
    }

    /**
     * Sets the frequency penalty strength.
     *
     * @param freqPenalty penalty value
     */
    public void setFreqPenalty(final float freqPenalty) {
        this.freqPenalty = freqPenalty;
    }

    /**
     * Returns the dynamic temperature modifier.
     *
     * @return dynamicTemperature
     */
    public float getDynamicTemperature() {
        return dynamicTemperature;
    }

    /**
     * Sets the dynamic temperature scaling factor.
     *
     * @param dynamicTemperature dynamic temperature value
     */
    public void setDynamicTemperature(final float dynamicTemperature) {
        this.dynamicTemperature = dynamicTemperature;
    }

    /**
     * Returns the presence penalty.
     *
     * @return presencePenalty
     */
    public float getPresencePenalty() {
        return presencePenalty;
    }

    /**
     * Sets the presence penalty strength.
     *
     * @param presencePenalty penalty value
     */
    public void setPresencePenalty(final float presencePenalty) {
        this.presencePenalty = presencePenalty;
    }

    /**
     * Returns the penalty last counter.
     *
     * @return penaltyLastN
     */
    public int getPenaltyLastN() {
        return penaltyLastN;
    }

    /**
     * Sets how many recent tokens are considered for penalties.
     *
     * @param penaltyLastN number of tokens
     */
    public void setPenaltyLastN(final int penaltyLastN) {
        this.penaltyLastN = penaltyLastN;
    }

    /**
     * Returns the dryMultiplier.
     *
     * @return dryMultiplier
     */
    public float getDryMultiplier() {
        return dryMultiplier;
    }

    /**
     * Sets the DRY sampler multiplier.
     *
     * @param dryMultiplier multiplier value
     */
    public void setDryMultiplier(final float dryMultiplier) {
        this.dryMultiplier = dryMultiplier;
    }

    /**
     * Returns the dryBase.
     *
     * @return dryBase
     */
    public float getDryBase() {
        return dryBase;
    }

    /**
     * Sets the DRY sampler base value.
     *
     * @param dryBase base value
     */
    public void setDryBase(final float dryBase) {
        this.dryBase = dryBase;
    }

    /**
     * Returns the dryAllowedLength.
     *
     * @return dryAllowedLength
     */
    public int getDryAllowedLength() {
        return dryAllowedLength;
    }

    /**
     * Sets the DRY sampler allowed length.
     *
     * @param dryAllowedLength allowed length
     */
    public void setDryAllowedLength(final int dryAllowedLength) {
        this.dryAllowedLength = dryAllowedLength;
    }

    /**
     * Returns the dryPenaltyLastN.
     *
     * @return dryPenaltyLastN
     */
    public int getDryPenaltyLastN() {
        return dryPenaltyLastN;
    }

    /**
     * Sets the DRY sampler penalty window.
     *
     * @param dryPenaltyLastN penalty window
     */
    public void setDryPenaltyLastN(final int dryPenaltyLastN) {
        this.dryPenaltyLastN = dryPenaltyLastN;
    }

    /**
     * Returns the rngSeed.
     *
     * @return rngSeed
     */
    public int getRngSeed() {
        return rngSeed;
    }

    /**
     * Sets the RNG seed for deterministic sampling.
     *
     * @param rngSeed seed value
     */
    public void setRngSeed(final int rngSeed) {
        this.rngSeed = rngSeed;
    }

    /**
     * Returns the llama.cpp max token generation limit.
     *
     * @return max token generation limit
     */
    public int getMaxTokens() {
        return maxTokens;
    }

    /**
     * Sets the llama.cpp max token generation limit.
     *
     * @param maxTokens max token generation limit
     */
    public void setMaxTokens(final int maxTokens) {
        this.maxTokens = maxTokens;
    }

    /**
     * Returns the llama.cpp soft limit.
     *
     * @return soft limit
     */
    public int getSoftLimit() {
        return softLimit;
    }

    /**
     * Sets the llama.cpp soft limit.
     *
     * @param softLimit soft limit
     */
    public void setSoftLimit(final int softLimit) {
        this.softLimit = softLimit;
    }

    /**
     * Returns the llama.cpp soft limit penalty.
     *
     * @return soft limit penalty
     */
    public float getSoftLimitPenalty() {
        return softLimitPenalty;
    }

    /**
     * Sets the llama.cpp soft limit penalty.
     *
     * @param softLimitPenalty soft limit penalty
     */
    public void setSoftLimitPenalty(final float softLimitPenalty) {
        this.softLimitPenalty = softLimitPenalty;
    }

}

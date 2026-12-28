package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Map;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** Generation details that remain unchanged when a summary or its model settings are edited. */
@Entity
@Table(name = "summary_details")
@Immutable
public class SummaryDetails extends SharedEntity {

    /** Original summary registration. */
    @Column(name = "summary_model_id")
    private Long modelId;

    /** Display name at generation time. */
    private String model;

    /** Configured share of chat context to summarize. */
    private Integer batchPercent;

    /** Measured share of chat context included in this summary, when available. */
    private Double contextPercent;

    /**
     * Reconnects a saved summary to the working registration created by a restore.
     *
     * @param restoredIds original and restored registration IDs
     * @return the details with the restored registration ID
     */
    public SummaryDetails restoreModel(final Map<Long, Long> restoredIds) {
        return new SummaryDetails(restoredIds.getOrDefault(modelId, modelId), model, batchPercent, contextPercent);
    }

    /** Constructor for JPA. */
    protected SummaryDetails() {
    }

    /**
     * @param modelId original summary registration
     * @param model display name at generation time
     * @param batchPercent configured share of chat context to summarize
     * @param contextPercent measured share of chat context included in this summary, when available
     */
    @JsonCreator
    public SummaryDetails(
            @JsonProperty("modelId") final Long modelId,
            @JsonProperty("model") final String model,
            @JsonProperty("batchPercent") final Integer batchPercent,
            @JsonProperty("contextPercent") final Double contextPercent) {
        if (modelId == null || modelId <= 0 || model == null || model.isBlank() || model.length() > 255
                || batchPercent == null || batchPercent < 1 || batchPercent > 100
                || contextPercent != null && (!Double.isFinite(contextPercent) || contextPercent < 0)) {
            throw new IllegalArgumentException("Invalid summary generation details");
        }
        this.modelId = modelId;
        this.model = model;
        this.batchPercent = batchPercent;
        this.contextPercent = contextPercent;
    }

    /** @return original summary registration */
    @JsonProperty("modelId")
    public Long modelId() {
        return modelId;
    }

    /** @return display name at generation time */
    @JsonProperty("model")
    public String model() {
        return model;
    }

    /** @return configured share of chat context to summarize */
    @JsonProperty("batchPercent")
    public Integer batchPercent() {
        return batchPercent;
    }

    /** @return measured share of chat context included in this summary, when available */
    @JsonProperty("contextPercent")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable Double contextPercent() {
        return contextPercent;
    }
}

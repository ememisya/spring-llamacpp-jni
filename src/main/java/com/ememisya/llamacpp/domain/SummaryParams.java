package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** Summary settings shared by model registrations. */
@Entity
@Table(name = "summary_params")
@Immutable
public class SummaryParams extends SharedEntity {

    /** Optional instruction appended to the summary prompt. */
    @Patchable
    @Lob
    @Column(name = "summary_last_user_message")
    private String lastUserMessage;

    /** Role of summaries prepended to the regular chat prompt. */
    @Patchable
    @Enumerated(EnumType.STRING)
    @Column(name = "summary_role")
    private ChatMessageRole role;

    /** Chat context usage at which to start summarizing. */
    @Patchable
    @Column(name = "summary_trigger_percent")
    private int triggerPercent;

    /** Share of the chat context to summarize at a time. */
    @Patchable
    @Column(name = "summary_batch_percent")
    private int batchPercent;

    /** Whether earlier summaries are available to the summarizer. */
    @Patchable
    @Column(name = "summary_include_previous")
    private boolean includePrevious;

    /** @return a new profile with the default settings */
    public static SummaryParams defaults() {
        return new SummaryParams(null, ChatMessageRole.USER, 75, 25, true);
    }

    /** Constructor for JPA. */
    protected SummaryParams() {
    }

    /**
     * @param lastUserMessage optional instruction appended to the summary prompt
     * @param role role of summaries prepended to the regular chat prompt
     * @param triggerPercent chat context usage at which to start summarizing
     * @param batchPercent share of the chat context to summarize at a time
     * @param includePrevious whether earlier summaries are available to the summarizer
     */
    @JsonCreator
    public SummaryParams(
            @JsonProperty("lastUserMessage") final String lastUserMessage,
            @JsonProperty("role") final ChatMessageRole role,
            @JsonProperty("triggerPercent") final int triggerPercent,
            @JsonProperty("batchPercent") final int batchPercent,
            @JsonProperty("includePrevious") final boolean includePrevious) {
        if (role == null || triggerPercent < 1 || triggerPercent > 100 || batchPercent < 1 || batchPercent > 100) {
            throw new IllegalArgumentException("Choose a summary role and percentages between 1 and 100");
        }
        this.lastUserMessage = lastUserMessage;
        this.role = role;
        this.triggerPercent = triggerPercent;
        this.batchPercent = batchPercent;
        this.includePrevious = includePrevious;
    }

    /** @return optional instruction appended to the summary prompt */
    @JsonProperty("lastUserMessage")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable String lastUserMessage() {
        return lastUserMessage;
    }

    /** @return role of summaries prepended to the regular chat prompt */
    @JsonProperty("role")
    public ChatMessageRole role() {
        return role;
    }

    /** @return chat context usage at which to start summarizing */
    @JsonProperty("triggerPercent")
    public int triggerPercent() {
        return triggerPercent;
    }

    /** @return share of the chat context to summarize at a time */
    @JsonProperty("batchPercent")
    public int batchPercent() {
        return batchPercent;
    }

    /** @return whether earlier summaries are available to the summarizer */
    @JsonProperty("includePrevious")
    public boolean includePrevious() {
        return includePrevious;
    }
}

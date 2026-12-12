package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Lob;
import org.jspecify.annotations.Nullable;

/**
 * Options owned by a summary model.
 *
 * @param lastUserMessage optional instruction appended to the summary prompt
 * @param role role of summaries prepended to the regular chat prompt
 * @param triggerPercent chat context usage at which to start summarizing
 * @param batchPercent share of the chat context to summarize at a time
 * @param includePrevious whether earlier summaries are available to the summarizer
 */
@Embeddable
public record SummaryParams(
        @Patchable @Lob @Column(name = "summary_last_user_message")
        @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable String lastUserMessage,
        @Patchable @Enumerated(EnumType.STRING) @Column(name = "summary_role") ChatMessageRole role,
        @Patchable @Column(name = "summary_trigger_percent") int triggerPercent,
        @Patchable @Column(name = "summary_batch_percent") int batchPercent,
        @Patchable @Column(name = "summary_include_previous") boolean includePrevious) {

    /** Defaults for a new summary registration. */
    public static final SummaryParams DEFAULTS = new SummaryParams(null, ChatMessageRole.USER, 75, 25, true);

    /** Validates the role and compaction percentages. */
    public SummaryParams {
        if (role == null || triggerPercent < 1 || triggerPercent > 100 || batchPercent < 1 || batchPercent > 100) {
            throw new IllegalArgumentException("Choose a summary role and percentages between 1 and 100");
        }
    }
}

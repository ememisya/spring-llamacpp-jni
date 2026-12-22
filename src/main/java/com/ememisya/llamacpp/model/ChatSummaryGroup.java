package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.SummaryDetails;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Summary text and references to the original entries in the request or response transcript.
 *
 * @param content summary text
 * @param messageIndexes zero-based positions in the accompanying messages array
 * @param details summary model and context information, when recorded
 */
public record ChatSummaryGroup(String content, List<Integer> messageIndexes,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable SummaryDetails details) {

    /**
     * Creates a summary with no recorded generation details.
     *
     * @param content summary text
     * @param messageIndexes positions in the transcript
     */
    public ChatSummaryGroup(final String content, final List<Integer> messageIndexes) {
        this(content, messageIndexes, null);
    }
}

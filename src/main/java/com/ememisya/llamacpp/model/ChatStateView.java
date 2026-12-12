package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * HTTP representation of a saved or restored state.
 *
 * @param id saved state identifier
 * @param timestamp time the state was saved
 * @param modelEntryId active model identifier
 * @param chatParams settings for the active model, or unassigned settings
 * @param modelChatParams settings indexed by registration ID
 * @param modelEntries registrations captured by the state
 * @param configuration feature assignments and ordered routing rules
 * @param messages transcript in message order
 * @param summaries editable groups that refer to the transcript
 */
public record ChatStateView(Long id, LocalDateTime timestamp, @Nullable Long modelEntryId, ChatParams chatParams,
        Map<Long, ChatParams> modelChatParams, List<ModelRegistration> modelEntries,
        ChatStateConfiguration configuration, List<ChatMessage> messages,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ChatSummaryGroup> summaries) {
}

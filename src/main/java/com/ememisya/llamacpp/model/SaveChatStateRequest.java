package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.DraftReference;
import com.ememisya.llamacpp.domain.StatePreferences;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Request to save a conversation and its generation settings.
 *
 * @param modelEntryId model associated with the state
 * @param chatParams active model settings
 * @param messages ordered conversation transcript
 * @param summaries editable groups that refer to the transcript
 * @param name optional display name
 * @param preferences saved browser settings and input drafts
 * @param draftReferences embedded image attachments for the unsent prompt
 */
public record SaveChatStateRequest(@Nullable Long modelEntryId, ChatParams chatParams, List<ChatMessage> messages,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ChatSummaryGroup> summaries,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String name,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StatePreferences preferences,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<DraftReference> draftReferences) {
}

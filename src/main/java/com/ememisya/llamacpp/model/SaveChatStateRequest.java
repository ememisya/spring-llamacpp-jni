package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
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
 */
public record SaveChatStateRequest(@Nullable Long modelEntryId, ChatParams chatParams, List<ChatMessage> messages,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ChatSummaryGroup> summaries) {
}

package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import java.util.List;

/**
 * Compacts part of a conversation using a dedicated summary model.
 *
 * @param modelEntryId model that generates the summary
 * @param chatModelId model to restore before continuing the turn
 * @param chatParams summary model generation settings
 * @param messages summary prompt and conversation excerpt
 */
public record SummaryRequest(long modelEntryId, long chatModelId, ChatParams chatParams, List<ChatMessage> messages) {

    /** Defaults omitted generation settings and validates the two model IDs. */
    public SummaryRequest {
        if (modelEntryId <= 0 || chatModelId <= 0) {
            throw new IllegalArgumentException("Choose a summary model and a chat model");
        }
        chatParams = chatParams == null ? new ChatParams() : chatParams;
        messages = messages == null ? List.of() : messages;
    }
}

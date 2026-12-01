package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import java.util.List;
import java.util.Map;

/**
 * Request to save a conversation and its generation settings.
 *
 * @param modelEntryId model associated with the state
 * @param chatParams active model settings
 * @param messages ordered conversation transcript
 * @param modelChatParams working settings from a previously loaded state, indexed by model ID
 * @param configuration feature slots and routing rules from the working state
 */
public record SaveChatStateRequest(Long modelEntryId, ChatParams chatParams,
        List<ChatMessage> messages, Map<Long, ChatParams> modelChatParams, ChatStateConfiguration configuration) {

    /**
     * Creates a snapshot from the active settings and current catalog configuration.
     *
     * @param modelEntryId model associated with the state
     * @param chatParams active model settings
     * @param messages ordered conversation transcript
     */
    public SaveChatStateRequest(final Long modelEntryId, final ChatParams chatParams, final List<ChatMessage> messages) {
        this(modelEntryId, chatParams, messages, null, null);
    }
}

package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Text context for Draw Scene. The server supplies the model and its instructions.
 * @param messages current summaries and unsummarized conversation
 * @param chatModelSystemMessage active chat system message at the start of the turn
 */
public record ScenePromptRequest(List<ChatMessage> messages, @Nullable String chatModelSystemMessage) {

    /** Ignore prior image turns and reject a missing scene. */
    public ScenePromptRequest {
        if (messages == null || messages.stream().anyMatch(message -> message == null || message.getRole() == null
                || message.getContent() == null)) {
            throw new IllegalArgumentException("Each scene message must have a role and content");
        }
        messages = ChatRequest.textMessages(messages);
        if (messages.stream().allMatch(message -> message.getContent().isBlank())) {
            throw new IllegalArgumentException("Supply conversation text for Draw Scene");
        }
    }
}

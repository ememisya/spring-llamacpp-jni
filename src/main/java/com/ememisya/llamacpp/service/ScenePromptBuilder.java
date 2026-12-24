package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ScenePromptParams;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Builds the conversation sent to the scene model without changing the transcript or the saved template. */
final class ScenePromptBuilder {
    /** Static utility. */
    private ScenePromptBuilder() {
    }

    /**
     * @param params instructions from the scene prompt registration
     * @param request conversation and active chat system message
     * @return messages ready for the scene model's chat template
     */
    static List<ChatMessage> messages(final ScenePromptParams params, final ScenePromptRequest request) {
        final String system = params.systemMessage().replace(ScenePromptParams.CHAT_SYSTEM_PLACEHOLDER,
                Objects.toString(request.chatModelSystemMessage(), ""));
        final var messages = new ArrayList<>(request.messages());
        if (!system.isBlank()) {
            // A summary may already occupy the template's single system message.
            final String summary = messages.get(0).getRole() == ChatMessageRole.SYSTEM
                    ? "\n\n" + messages.remove(0).getContent() : "";
            messages.add(0, new ChatMessage(ChatMessageRole.SYSTEM, system + summary));
        }
        messages.add(new ChatMessage(ChatMessageRole.USER, params.imagePromptGenerationMessage()));
        return messages;
    }
}

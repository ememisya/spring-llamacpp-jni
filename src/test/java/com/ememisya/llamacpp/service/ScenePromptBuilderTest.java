package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ScenePromptParams;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Scene template composition requires neither a model nor a chat generation profile. */
class ScenePromptBuilderTest {
    /** Original text supplied by the conversation. */
    private final List<ChatMessage> context = List.of(new ChatMessage(ChatMessageRole.ASSISTANT, "At sea."));

    /** @param instruction missing or blank final instruction */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void fallsBackToDefaultsWithoutAnActiveChat(final String instruction) {
        final var params = new ScenePromptParams(null, instruction);
        assertEquals(ScenePromptParams.CHAT_SYSTEM_PLACEHOLDER, params.systemMessage());
        final var messages = ScenePromptBuilder.messages(params, new ScenePromptRequest(context, null));
        assertEquals(List.of(ChatMessageRole.ASSISTANT, ChatMessageRole.USER), messages.stream().map(ChatMessage::getRole).toList());
        assertEquals(ScenePromptParams.defaults().imagePromptGenerationMessage(), messages.get(1).getContent());
    }

    /** Literal substitution is per-turn and leaves the generation message untouched. */
    @Test
    void resolvesEveryPlaceholderOnlyInTheSystemTemplate() {
        final String token = ScenePromptParams.CHAT_SYSTEM_PLACEHOLDER;
        final var params = new ScenePromptParams(token + " / " + token, "Draw " + token);
        for (final String system : List.of("First $1", "Second \\ path")) {
            final var messages = ScenePromptBuilder.messages(params, new ScenePromptRequest(context, system));
            assertEquals(List.of(system + " / " + system, "At sea.", "Draw " + token),
                    messages.stream().map(ChatMessage::getContent).toList());
        }
    }

    /** An explicitly empty template suppresses chat instructions while preserving an existing summary. */
    @Test
    void preservesSummaryWhenChatInstructionsAreDisabled() {
        final var summary = new ChatMessage(ChatMessageRole.SYSTEM, "Earlier context");
        final var request = new ScenePromptRequest(List.of(summary, context.get(0)), "Do not include");
        final var messages = ScenePromptBuilder.messages(new ScenePromptParams("", "Draw"), request);
        assertEquals(List.of("Earlier context", "At sea.", "Draw"), messages.stream().map(ChatMessage::getContent).toList());
        assertEquals(2, request.messages().size());
    }
}

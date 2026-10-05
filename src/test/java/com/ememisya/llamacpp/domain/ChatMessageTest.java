package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.model.ChatRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link ChatMessage}.
 */
class ChatMessageTest {

    /**
     * Default constructor required by Checkstyle.
     */
    ChatMessageTest() {
    }

    /** Null metadata clears optional scores and a null transcript becomes an empty prompt. */
    @Test
    void clearsOptionalClassifierDataAndNormalizesNullPrompts() {
        final var message = new ChatMessage(ChatMessageRole.ASSISTANT, "Hello.");
        final var sentence = new ChatSentenceEmotion();
        sentence.setScores(Map.of("joy", 30.0));
        message.setEmotion(Map.of("joy", 70.0));
        message.setSentenceEmotions(List.of(sentence));

        message.setEmotion(null);
        message.setSentenceEmotions(null);
        sentence.setScores(null);
        assertTrue(message.getEmotion().isEmpty());
        assertTrue(message.getSentenceEmotions().isEmpty());
        assertTrue(sentence.getScores().isEmpty());
        final var request = new ChatRequest();
        request.setMessages(null);
        assertTrue(request.getMessages().isEmpty());
    }

    /**
     * Tests no-arg constructor and field accessors.
     */
    @Test
    @DisplayName("Should initialize ChatMessage using no-arg constructor and setters")
    void testNoArgConstructorAndSetters() {
        ChatMessage message = new ChatMessage();
        message.setRole(ChatMessageRole.USER);
        message.setContent("Hello World");

        assertNull(message.getId());
        assertEquals(ChatMessageRole.USER, message.getRole());
        assertEquals("Hello World", message.getContent());
    }

    /**
     * Tests parameterized constructor initialization.
     */
    @Test
    @DisplayName("Should initialize ChatMessage using parameterized constructor")
    void testParameterizedConstructor() {
        ChatMessage message = new ChatMessage(ChatMessageRole.SYSTEM, "You are a helpful assistant.");

        assertNull(message.getId());
        assertEquals(ChatMessageRole.SYSTEM, message.getRole());
        assertEquals("You are a helpful assistant.", message.getContent());
    }
}

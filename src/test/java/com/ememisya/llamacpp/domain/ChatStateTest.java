package com.ememisya.llamacpp.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link ChatState}.
 */
class ChatStateTest {

    /**
     * Default constructor required by Checkstyle.
     */
    ChatStateTest() {
    }

    /**
     * Tests parameterized constructor initialization.
     */
    @Test
    @DisplayName("Should initialize ChatState using parameterized constructor")
    void testParameterizedConstructor() {
        LocalDateTime now = LocalDateTime.now();
        ChatParams params = new ChatParams();
        ChatState log = new ChatState(now, params);

        assertNull(log.getId());
        assertEquals(now, log.getTimestamp());
        assertEquals(params, log.getUnassignedChatParams());
    }
}

package com.ememisya.llamacpp.model;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks summary request validation before any model is loaded. */
class SummaryRequestTest {

    /**
     * Both the summary model and the chat model to restore must be identified.
     *
     * @param summaryId model used for compaction
     * @param chatId model used to resume chat
     */
    @ParameterizedTest
    @CsvSource({"0,1", "1,0", "-1,1", "1,-1"})
    void requiresPositiveIds(final long summaryId, final long chatId) {
        assertThrows(IllegalArgumentException.class, () -> new SummaryRequest(summaryId, chatId, null, null));
    }

    /** Default settings must be independent across concurrent requests. */
    @Test
    void suppliesPerRequestDefaults() {
        final var first = new SummaryRequest(1, 2, null, null);
        final var second = new SummaryRequest(1, 2, null, null);
        assertNotSame(first.chatParams(), second.chatParams());
        assertEquals(List.of(), first.messages());
    }
}

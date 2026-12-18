package com.ememisya.llamacpp.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks the settings accepted for conversation compaction. */
class SummaryParamsTest {

    /** Each summary needs a role when it is inserted back into the chat. */
    @Test
    void requiresRole() {
        assertThrows(IllegalArgumentException.class, () -> new SummaryParams(null, null, 75, 25, true));
    }

    /**
     * Checks that each percentage is validated independently.
     *
     * @param trigger context usage threshold
     * @param batch amount of the transcript to compact
     */
    @ParameterizedTest
    @CsvSource({"0,25", "101,25", "75,0", "75,101"})
    void rejectsInvalidPercentages(final int trigger, final int batch) {
        assertThrows(IllegalArgumentException.class,
                () -> new SummaryParams(null, ChatMessageRole.USER, trigger, batch, true));
    }

    /** The smallest batch and a completely full context are both valid. */
    @Test
    void acceptsPercentageLimits() {
        final var settings = new SummaryParams(null, ChatMessageRole.USER, 100, 1, true);
        assertEquals(100, settings.triggerPercent());
        assertEquals(1, settings.batchPercent());
    }
}

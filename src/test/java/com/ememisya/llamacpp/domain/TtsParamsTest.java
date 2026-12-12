package com.ememisya.llamacpp.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Validation of the speech-only settings used by both generation modes. */
class TtsParamsTest {

    /** Accepts boundary values and rejects invalid settings at construction. */
    @Test
    void validatesSpeechSettings() {
        assertThrows(IllegalArgumentException.class, () -> new TtsParams(0, false, null, null, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new TtsParams(2, true, 0, null, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new TtsParams(2, true, 10, -1, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new TtsParams(2, false, null, null, Float.NaN, null));
        assertThrows(IllegalArgumentException.class, () -> new TtsParams(2, false, null, null, 0.9f, null));
        assertThrows(IllegalArgumentException.class, () -> new TtsParams(2, false, null, null, 1, 0));
        final var parameters = new TtsParams(1, true, 1, 0, 1.25f, 7885);
        assertEquals(1, parameters.playSteps());
        assertEquals(0, parameters.stride());
        assertEquals(1.25f, parameters.repeatPenalty());
        assertEquals(7885, parameters.gpuMemoryBudgetMiB());
    }
}

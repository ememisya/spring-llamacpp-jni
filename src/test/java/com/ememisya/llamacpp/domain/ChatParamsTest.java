package com.ememisya.llamacpp.domain;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests for {@link ChatParams}.
 */
class ChatParamsTest {

    /** Stream settings accept their boundary values and reject invalid sizes or penalties. */
    @Test
    void validatesAndCopiesParlerSettings() {
        final var settings = new ChatParams();
        assertThrows(IllegalArgumentException.class, () -> settings.setPlaySteps(0));
        assertThrows(IllegalArgumentException.class, () -> settings.setStride(-1));
        assertThrows(IllegalArgumentException.class,
                () -> settings.setTtsRepeatPenalty(Float.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> settings.setTtsRepeatPenalty(0.9f));
        assertThrows(IllegalArgumentException.class,
                () -> settings.setGpuMemoryBudgetMiB(0));
        settings.setPlaySteps(1);
        settings.setStride(0);
        settings.setTtsRepeatPenalty(1.25f);
        settings.setGpuMemoryBudgetMiB(7885);
        final var copy = new ChatParams(settings);
        assertEquals(1, copy.getPlaySteps());
        assertEquals(0, copy.getStride());
        assertEquals(1.25f, copy.getTtsRepeatPenalty());
        assertEquals(7885, copy.getGpuMemoryBudgetMiB());
    }

    /** A replacement phrase list skips blank rows, and null clears it. */
    @Test
    void normalizesBannedPhrases() {
        final var settings = new ChatParams();
        settings.setBannedPhrases(Arrays.asList(null, " ", " phrase "));
        assertEquals(List.of("phrase"), settings.getBannedPhrases());
        settings.setBannedPhrases(null);
        assertEquals(List.of(), settings.getBannedPhrases());
    }

    /**
     * Default constructor required by Checkstyle.
     */
    ChatParamsTest() {
    }

    /**
     * Tests default field initialization values.
     */
    @Test
    @DisplayName("Should initialize ChatParams with default values")
    void testDefaultValues() {
        ChatParams params = new ChatParams();

        assertNull(params.getModelEntryId());
        assertEquals(18432, params.getContextSize());
        assertEquals(4096, params.getBatchSize());
        assertEquals(512, params.getuBatchSize());
        assertEquals(0.8023f, params.getTemperature(), 0.0001f);
        assertEquals(0.05f, params.getMinP(), 0.0001f);
        assertEquals(1.0543f, params.getRepeatPenalty(), 0.0001f);
        assertEquals(0.05f, params.getFreqPenalty(), 0.0001f);
        assertEquals(0.1465f, params.getDynamicTemperature(), 0.0001f);
        assertEquals(0.023f, params.getPresencePenalty(), 0.0001f);
        assertEquals(64, params.getPenaltyLastN());
        assertEquals(0.523f, params.getDryMultiplier(), 0.0001f);
        assertEquals(1.75f, params.getDryBase(), 0.0001f);
        assertEquals(2, params.getDryAllowedLength());
        assertEquals(512, params.getDryPenaltyLastN());
        assertEquals(42, params.getRngSeed());
    }

    /**
     * Tests field mutations via setters.
     */
    @Test
    @DisplayName("Should modify ChatParams fields via setters")
    void testSettersAndGetters() {
        ChatParams params = new ChatParams();
        params.setScratchPad("Draft content");
        params.setContextSize(2048);
        params.setBatchSize(256);
        params.setuBatchSize(64);
        params.setTemperature(0.7f);
        params.setMinP(0.1f);
        params.setRepeatPenalty(1.1f);
        params.setFreqPenalty(0.01f);
        params.setDynamicTemperature(0.2f);
        params.setPresencePenalty(0.05f);
        params.setPenaltyLastN(32);
        params.setDryMultiplier(0.4f);
        params.setDryBase(1.5f);
        params.setDryAllowedLength(4);
        params.setDryPenaltyLastN(256);
        params.setRngSeed(12345);

        assertEquals("Draft content", params.getScratchPad());
        assertEquals(2048, params.getContextSize());
        assertEquals(256, params.getBatchSize());
        assertEquals(64, params.getuBatchSize());
        assertEquals(0.7f, params.getTemperature(), 0.0001f);
        assertEquals(0.1f, params.getMinP(), 0.0001f);
        assertEquals(1.1f, params.getRepeatPenalty(), 0.0001f);
        assertEquals(0.01f, params.getFreqPenalty(), 0.0001f);
        assertEquals(0.2f, params.getDynamicTemperature(), 0.0001f);
        assertEquals(0.05f, params.getPresencePenalty(), 0.0001f);
        assertEquals(32, params.getPenaltyLastN());
        assertEquals(0.4f, params.getDryMultiplier(), 0.0001f);
        assertEquals(1.5f, params.getDryBase(), 0.0001f);
        assertEquals(4, params.getDryAllowedLength());
        assertEquals(256, params.getDryPenaltyLastN());
        assertEquals(12345, params.getRngSeed());
    }
}

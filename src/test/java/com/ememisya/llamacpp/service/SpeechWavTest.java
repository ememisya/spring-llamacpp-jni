package com.ememisya.llamacpp.service;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks that WAV assembly rejects PCM that cannot be played. */
class SpeechWavTest {

    /** Empty data and clip boundaries that split 16-bit samples are invalid. */
    @Test
    void rejectsEmptyAudioAndOddLengthClips() {
        assertThrows(IllegalStateException.class, () -> SpeechWav.assemble(List.of(""), 44_100));
        assertThrows(IllegalStateException.class, () -> SpeechWav.assemble(List.of("AQ==", "Ag=="), 44_100));
    }
}

package com.ememisya.llamacpp.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Synthetic headers exercise sample validation without recordings. */
class VoiceSampleTest {
    /**
     * @param tagged prepend an ID3 tag with a non-zero payload
     * @return synthetic Layer III header and padding
     */
    private static byte[] frame(final boolean tagged) {
        final int start = tagged ? 140 : 0;
        final byte[] audio = new byte[start + 417];
        if (tagged) {
            audio[0] = 'I';
            audio[1] = 'D';
            audio[2] = '3';
            audio[3] = 4;
            audio[8] = 1;
            audio[9] = 2;
        }
        audio[start] = -1;
        audio[start + 1] = (byte) 0xfb;
        audio[start + 2] = (byte) 0x90;
        return audio;
    }

    /** @param tagged sample includes ID3 metadata */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void copiesTheOriginalSampleIntoIndependentStorage(final boolean tagged) {
        final var sample = new VoiceSample("  Sample  ", frame(tagged));
        final var copy = sample.copy();
        assertEquals("Sample", copy.getName());
        assertEquals("audio/mpeg", copy.getMediaType());
        assertArrayEquals(sample.audio(), copy.audio());
        assertNotSame(sample.audio(), copy.audio());
    }

    /** Reject truncated, mislabeled and impossible sample encodings. */
    @Test
    void rejectsInvalidSampleHeaders() {
        final var tag = frame(true);
        tag[6] = -1;
        for (final byte[] data : new byte[][]{tag, Arrays.copyOf(frame(true), 141),
                "RIFF".getBytes(StandardCharsets.US_ASCII), new byte[3], new byte[VoiceSample.MAX_BYTES + 1]}) {
            assertThrows(IllegalArgumentException.class, () -> new VoiceSample("Sample", data));
        }
        for (final int[] corruption : new int[][]{{0, 0}, {1, 0xeb}, {1, 0xff}, {2, 0}, {2, 0xff}, {2, 0x9c}}) {
            final byte[] data = frame(false);
            data[corruption[0]] = (byte) corruption[1];
            assertThrows(IllegalArgumentException.class, () -> new VoiceSample("Sample", data));
        }
        for (final String name : new String[]{null, "", "  ", "a".repeat(256)}) {
            assertThrows(IllegalArgumentException.class, () -> new VoiceSample(name, frame(false)));
        }
    }
}

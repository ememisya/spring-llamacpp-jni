package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.jni.SpeechOptions;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Covers the typed worker protocol without requiring a model or accelerator. */
class WireTest {
    /** @throws IOException on invalid binary frames */
    @Test
    void transfersLargeArrayTypesWithoutRoundingOrConvertingPixelsToText() throws IOException {
        final int[][] pictures = {{0, 0xff00ff00, 0x80ff00ff}, {}, null, {1, 2}};
        final int[][] copy = (int[][]) Wire.decode(Wire.encode(pictures), int[][].class);
        assertArrayEquals(pictures[0], copy[0]);
        assertArrayEquals(pictures[1], copy[1]);
        assertNull(copy[2]);
        assertArrayEquals(pictures[3], copy[3]);
        final float[][] features = {{0.3f, -0.7f}, {Float.MIN_NORMAL, Float.MAX_VALUE}};
        final float[][] embeddings = (float[][]) Wire.decode(Wire.encode(features), float[][].class);
        assertArrayEquals(features[0], embeddings[0]);
        assertArrayEquals(features[1], embeddings[1]);
    }

    /** Malformed payloads are rejected before they can cause an oversized allocation. */
    @Test
    void rejectsInvalidFrameAndMatrixLengths() {
        for (final int length : new int[]{-1, (512 << 20) + 1, 2}) {
            final var bytes = ByteBuffer.allocate(4).putInt(length).array();
            final var input = new DataInputStream(new ByteArrayInputStream(bytes));
            assertThrows(IOException.class, () -> Wire.bytes(input));
        }
        assertThrows(IOException.class, () -> Wire.decode(new byte[3], int[].class));
        for (final int[] header : new int[][]{{}, {-1}, {2}, {1, -2}, {1, 2, 42}, {0, 42}}) {
            final var bytes = ByteBuffer.allocate(header.length * Integer.BYTES);
            bytes.asIntBuffer().put(header);
            assertThrows(IOException.class, () -> Wire.decode(bytes.array(), int[][].class));
            assertThrows(IOException.class, () -> Wire.decode(bytes.array(), float[][].class));
        }
    }

    /** @throws IOException on invalid structured arguments */
    @Test
    void carriesBothSpeechOptionsAndContextParameters() throws IOException {
        final var params = new ChatParams();
        params.setContextSize(4020);
        params.setSystemMessage("A test");
        final var copy = (ChatParams) Wire.decode(Wire.encode(params), ChatParams.class);
        assertEquals(4020, copy.getContextSize());
        assertEquals("A test", copy.getSystemMessage());
        final var codes = new SpeechOptions.Codebooks(8, 1, 0.95f);
        assertEquals(codes, Wire.decode(Wire.encode(codes), SpeechOptions.class));
        final var speech = new SpeechOptions.Projected(SpeechOptions.Representation.RESIDUAL,
                123, new byte[] {1, 2, 3});
        final var decoded = (SpeechOptions.Projected) Wire.decode(Wire.encode(speech), SpeechOptions.class);
        assertEquals(speech.projector(), decoded.projector());
        assertEquals(speech.representation(), decoded.representation());
        assertArrayEquals(speech.speaker(), decoded.speaker());
    }
}

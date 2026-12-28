package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.jni.SpeechOptions;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Type;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** Private, multiplexed IPC. Only fixed bridge signatures determine the decoded types. */
final class Wire {
    /** Frame kinds in both directions. */
    enum Kind { CALL, INTERRUPT, SUCCESS, ERROR, PIECE, STEP, MEMORY }

    /**
     * One request, event or terminal result.
     * @param id request or session identifier
     * @param kind message category
     * @param body encoded data
     */
    record Frame(int id, Kind kind, byte[] body) { }

    /** Structured arguments, without default typing or Java object deserialization. */
    static final ObjectMapper JSON = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxStringLength(128 << 20).build());
    }

    /** Input has exactly one reader. */
    private final DataInputStream input;
    /** Writes from different clip and loader threads are serialized per frame. */
    private final DataOutputStream output;

    /**
     * Configure low latency for preview tokens.
     * @param socket private process connection
     */
    Wire(final Socket socket) throws IOException {
        socket.setTcpNoDelay(true);
        input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    /**
     * Read one complete frame.
     * @return the next complete frame
     */
    Frame read() throws IOException {
        return new Frame(input.readInt(), Kind.values()[input.readUnsignedByte()], bytes(input));
    }

    /**
     * Send an indivisible frame.
     * @param id request or session identifier
     * @param kind message category
     * @param data binary payload
     */
    synchronized void send(final int id, final Kind kind, final byte[] data) throws IOException {
        output.writeInt(id);
        output.writeByte(kind.ordinal());
        output.writeInt(data.length);
        output.write(data);
        output.flush();
    }

    /**
     * Read a length-delimited argument or frame.
     * @param input framed input stream
     * @return the decoded payload
     */
    static byte[] bytes(final DataInputStream input) throws IOException {
        final int length = input.readInt();
        if (length < 0 || length > 512 << 20) {
            throw new IOException("Invalid worker frame size");
        }
        final byte[] data = new byte[length];
        input.readFully(data);
        return data;
    }

    /**
     * Keep large binary images and text out of JSON.
     * @param value typed payload
     * @return binary encoding
     */
    static byte[] encode(final Object value) throws IOException {
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        if (value instanceof int[] pixels) {
            final ByteBuffer bytes = ByteBuffer.allocate(pixels.length * Integer.BYTES);
            bytes.asIntBuffer().put(pixels);
            return bytes.array();
        }
        if (value instanceof int[][] || value instanceof float[][]) {
            return encodeMatrix((Object[]) value);
        }
        if (value instanceof String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        return JSON.writeValueAsBytes(value);
    }

    /**
     * Reconstruct only the expected declared Java type.
     * @param data binary payload
     * @param type expected argument type
     * @return the decoded value
     */
    static Object decode(final byte[] data, final Type type) throws IOException {
        if (type == void.class) {
            return null;
        }
        if (type == byte[].class) {
            return data;
        }
        if (type == int[].class) {
            if (data.length % Integer.BYTES != 0) {
                throw new IOException("Incomplete worker pixel data");
            }
            final int[] pixels = new int[data.length / Integer.BYTES];
            ByteBuffer.wrap(data).asIntBuffer().get(pixels);
            return pixels;
        }
        if (type == int[][].class || type == float[][].class) {
            return decodeMatrix(data, type == int[][].class);
        }
        if (type == String.class) {
            return new String(data, StandardCharsets.UTF_8);
        }
        if (type == SpeechOptions.class) {
            final var node = JSON.readTree(data);
            return node.has("projector") ? JSON.treeToValue(node, SpeechOptions.Projected.class)
                    : JSON.treeToValue(node, SpeechOptions.Codebooks.class);
        }
        return JSON.readValue(data, JSON.constructType(type));
    }

    /**
     * Transfer FLUX references and encoder embeddings as packed rows.
     * @param rows pixel or float arrays
     * @return encoded matrix preserving row lengths
     */
    private static byte[] encodeMatrix(final Object[] rows) {
        long words = rows.length + 1L;
        for (final Object row : rows) {
            if (row != null) {
                words += Array.getLength(row);
            }
        }
        final ByteBuffer bytes = ByteBuffer.allocate(Math.toIntExact(words * Integer.BYTES));
        bytes.putInt(rows.length);
        for (final Object row : rows) {
            if (row == null) {
                bytes.putInt(-1);
                continue;
            }
            final int length = Array.getLength(row);
            bytes.putInt(length);
            if (row instanceof int[] pixels) {
                bytes.asIntBuffer().put(pixels);
            } else {
                bytes.asFloatBuffer().put((float[]) row);
            }
            bytes.position(bytes.position() + length * Integer.BYTES);
        }
        return bytes.array();
    }

    /**
     * Preserve ragged and null rows so the JNI validator sees the original data.
     * @param data received matrix
     * @param pixels true for integer image references
     * @return matrix of the declared primitive type
     */
    private static Object[] decodeMatrix(final byte[] data, final boolean pixels) throws IOException {
        final ByteBuffer bytes = ByteBuffer.wrap(data);
        final int count = readLength(bytes, false);
        final Object[] rows = pixels ? new int[count][] : new float[count][];
        for (int i = 0; i < count; i++) {
            final int length = readLength(bytes, true);
            if (length >= 0) {
                if (pixels) {
                    final int[] row = new int[length];
                    bytes.asIntBuffer().get(row);
                    rows[i] = row;
                } else {
                    final float[] row = new float[length];
                    bytes.asFloatBuffer().get(row);
                    rows[i] = row;
                }
                bytes.position(bytes.position() + length * Integer.BYTES);
            }
        }
        if (bytes.hasRemaining()) {
            throw new IOException("Unexpected trailing worker data");
        }
        return rows;
    }

    /**
     * Check lengths against the actual payload before allocating rows or their contents.
     * @param bytes remaining matrix data
     * @param nullable whether the null row marker is valid
     * @return number of 32-bit words or the null row marker
     */
    private static int readLength(final ByteBuffer bytes, final boolean nullable) throws IOException {
        if (bytes.remaining() < Integer.BYTES) {
            throw new IOException("Missing worker matrix length");
        }
        final int length = bytes.getInt();
        if (length < (nullable ? -1 : 0) || length > bytes.remaining() / Integer.BYTES) {
            throw new IOException("Invalid worker matrix length");
        }
        return length;
    }
}

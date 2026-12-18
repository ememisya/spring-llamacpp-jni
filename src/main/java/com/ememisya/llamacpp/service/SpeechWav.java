package com.ememisya.llamacpp.service;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Writes one mono PCM WAV from the ordered Parler clips. */
final class SpeechWav {

    /** Size of the RIFF header preceding PCM data. */
    private static final int HEADER_SIZE = 44;

    /** Matches the PCM rate emitted by Parler. */
    private static final int SAMPLE_RATE = 44_100;

    /** Prevents construction of this utility class. */
    private SpeechWav() {
    }

    /**
     * Combines complete PCM samples under one little-endian WAV header.
     *
     * @param clips ordered base64-encoded signed 16-bit PCM
     * @return base64 WAV with a single header
     */
    static String assemble(final List<String> clips) {
        final Base64.Decoder decoder = Base64.getDecoder();
        final List<byte[]> samples = clips.stream().map(decoder::decode).toList();
        final long size = samples.stream().mapToLong(clip -> clip.length).sum();
        if (size == 0 || size > Integer.MAX_VALUE - HEADER_SIZE
                || samples.stream().anyMatch(clip -> clip.length % 2 != 0)) {
            throw new IllegalStateException("Invalid Parler PCM for WAV assembly");
        }
        final ByteBuffer wav = ByteBuffer.allocate(HEADER_SIZE + (int) size).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + (int) size);
        wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short) 1).putShort((short) 1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2);
        wav.putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt((int) size);
        samples.forEach(wav::put);
        return Base64.getEncoder().encodeToString(wav.array());
    }
}

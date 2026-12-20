package com.ememisya.llamacpp.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** OpenAI CLIP-L byte pair vocabulary, loaded only for FLUX.1 requests. */
final class ClipTokenizer {
    /** CLIP pre-tokenization expression. */
    private static final Pattern WORD = Pattern.compile("'s|'t|'re|'ve|'m|'ll|'d|\\p{L}+|\\p{N}|[^\\s\\p{L}\\p{N}]+",
            Pattern.UNICODE_CHARACTER_CLASS);
    /** Token IDs including word endings. */
    private static final Map<String, Integer> VOCAB = new HashMap<>();
    /** Pair priority by training order. */
    private static final Map<String, Integer> MERGES = new HashMap<>();
    /** Mapping from unsigned bytes to BPE characters. */
    private static final String[] SYMBOLS = new String[256];

    static {
        for (int i = 0; i < SYMBOLS.length; ++i) {
            if (i >= 33 && i <= 126 || i >= 161 && i <= 172 || i >= 174) {
                SYMBOLS[i] = Character.toString(i);
                VOCAB.put(SYMBOLS[i], VOCAB.size());
            }
        }
        int extra = 256;
        for (int i = 0; i < SYMBOLS.length; ++i) {
            if (SYMBOLS[i] == null) {
                SYMBOLS[i] = Character.toString(extra++);
                VOCAB.put(SYMBOLS[i], VOCAB.size());
            }
        }
        for (final String symbol : SYMBOLS) {
            VOCAB.put(symbol + "</w>", VOCAB.get(symbol) + 256);
        }
        try (var stream = new GZIPInputStream(Objects.requireNonNull(ClipTokenizer.class.getResourceAsStream("/clip/bpe.gz")));
                var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            reader.readLine();
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                MERGES.put(line, MERGES.size());
                VOCAB.put(line.replace(" ", ""), VOCAB.size());
            }
        } catch (final IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Static utility. */
    private ClipTokenizer() {
    }

    /**
     * @param prompt image description
     * @return start, up to 75 content tokens, and end of text
     */
    static int[] encode(final String prompt) {
        final var tokens = new ArrayList<Integer>();
        tokens.add(49406);
        final var matcher = WORD.matcher(Normalizer.normalize(prompt, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        while (tokens.size() < 76 && matcher.find()) {
            final var symbols = new ArrayList<String>();
            final byte[] bytes = matcher.group().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 2048) {
                throw new IllegalArgumentException("CLIP input contains an excessively long word");
            }
            for (final byte value : bytes) {
                symbols.add(SYMBOLS[Byte.toUnsignedInt(value)]);
            }
            symbols.set(symbols.size() - 1, symbols.get(symbols.size() - 1) + "</w>");
            merge(symbols);
            for (final String symbol : symbols) {
                if (tokens.size() == 76) {
                    break;
                }
                tokens.add(VOCAB.get(symbol));
            }
        }
        tokens.add(49407);
        return tokens.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Repeatedly combine all occurrences of the best ranked adjacent pair.
     * @param symbols byte symbols of a word
     */
    private static void merge(final ArrayList<String> symbols) {
        while (symbols.size() > 1) {
            int best = Integer.MAX_VALUE;
            int index = -1;
            for (int i = 1; i < symbols.size(); ++i) {
                final int rank = MERGES.getOrDefault(symbols.get(i - 1) + " " + symbols.get(i), Integer.MAX_VALUE);
                if (rank < best) {
                    best = rank;
                    index = i;
                }
            }
            if (index < 0) {
                return;
            }
            final String first = symbols.get(index - 1);
            final String second = symbols.get(index);
            for (int i = index; i < symbols.size(); ++i) {
                if (first.equals(symbols.get(i - 1)) && second.equals(symbols.get(i))) {
                    symbols.set(i - 1, first + second);
                    symbols.remove(i);
                }
            }
        }
    }
}

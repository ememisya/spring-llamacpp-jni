package com.ememisya.llamacpp.jni;

import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatMessage;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Checks Java exceptions raised by the JNI entry points for invalid requests. */
class LlamaCppNativeValidationTest {

    /** JNI bridge instance used by each test. */
    private final LlamaCpp bridge = new LlamaCpp();

    /** Loads the native library only when this Maven run compiled it. */
    @BeforeAll
    static void loadNativeLibraryWhenAvailable() {
        String library = System.mapLibraryName("llama_jni");
        var resource = LlamaCpp.class.getResource("/" + library);
        assumeTrue(resource != null,
                "JNI validation checks require -DcompileJNI");
        try {
            System.load(Path.of(resource.toURI()).toString());
        } catch (URISyntaxException error) {
            throw new IllegalStateException("Could not resolve the compiled JNI test library", error);
        }
    }

    /** Confirms native model and request validation raises argument exceptions. */
    @Test
    void rejectsMissingModelAndRequest() {
        IllegalArgumentException generationError = assertThrows(IllegalArgumentException.class,
                () -> bridge.generateChat(0, null, null, null));
        assertTrue(generationError.getMessage().contains("Model and request are required"));

        IllegalArgumentException pathError = assertThrows(IllegalArgumentException.class,
                () -> bridge.loadModel("", 0));
        assertEquals("Model path is empty", pathError.getMessage());
        assertThrows(IllegalArgumentException.class, () -> bridge.loadModel(null, 0));
        assertThrows(IllegalArgumentException.class, () -> bridge.loadTokenizer(null));
        assertThrows(IllegalArgumentException.class, () -> bridge.generateChatWithPreview(0, null, null,
                piece -> { throw new AssertionError("An invalid request cannot yield a preview"); }));
    }

    /** Rejects invalid image dimensions before attempting any model loads. */
    @Test
    void rejectsInvalidImageDimensions() {
        final byte[] bytes = {65};
        assertThrows(IllegalArgumentException.class,
                () -> bridge.generateImage(bytes, bytes, bytes, bytes, 513, 512, 16, 16.0f, 4096, 0, 0, 42,
                        3, 1, null, 1, null, null, null, null, 32768, false, 0.75f, null, null));
    }

    /** Image-to-image requires exactly one source and a supported transformer. */
    @Test
    void validatesImageModeBeforeLoadingWeights() {
        final byte[] bytes = {65};
        final int[] pixel = {1, 1, 0};
        for (final int[][] images : new int[][][] {null, {pixel, pixel}, {pixel}}) {
            final int version = images != null && images.length == 1 ? 3 : 2;
            final var error = assertThrows(IllegalArgumentException.class,
                    () -> bridge.generateImage(bytes, bytes, bytes, bytes, 128, 128, 2, 6.5f, 512, 0, 0, 42,
                            version, 1, null, 1, null, null, images, null, 32768, true, 0.75f, null, null));
            assertTrue(error.getMessage().contains("Image-to-image"));
        }
    }

    /** Confirms encoder and token count validate inputs. */
    @Test
    void rejectsMissingEncoderAndTokenCountInputs() {
        IllegalArgumentException encoderError = assertThrows(IllegalArgumentException.class,
                () -> bridge.encodeChat(0, null, null, false));
        assertTrue(encoderError.getMessage().contains("Model and request"));

        IllegalArgumentException countError = assertThrows(IllegalArgumentException.class,
                () -> bridge.countChatTokens(0, null));
        assertTrue(countError.getMessage().contains("Model is required"));
    }

    /** Counts tokens from a GGUF fixture that contains only metadata and vocabulary. */
    @Test
    void countsTokensWithoutModelWeights() {
        final String path = Path.of("src/native/llama.cpp/models/ggml-vocab-bert-bge.gguf").toString();
        bridge.initBackend();
        final var notifications = new AtomicInteger();
        LlamaCpp.setMemoryListener(notifications::incrementAndGet);
        try {
            final long tokenizer = bridge.loadTokenizer(path);
            try {
                assertTrue(bridge.countChatTokens(tokenizer,
                        List.of(new ChatMessage(ChatMessageRole.USER, "Hello world"))) > 0);
            } finally {
                bridge.freeModel(tokenizer);
            }
            assertEquals(2, notifications.get());
        } finally {
            LlamaCpp.setMemoryListener(null);
            bridge.freeBackend();
        }
    }

    /** All three speech representations must reject a missing model before allocation. */
    @Test
    void checksSpeechHandlesAndProjectorPathsBeforeInference() {
        final var params = new ChatParams();
        final var words = List.of(new ChatMessage(ChatMessageRole.USER, "Hello"));
        assertThrows(IllegalArgumentException.class, () -> bridge.generateSpeech(0, params, words, null, null));
        assertThrows(IllegalArgumentException.class, () -> bridge.generateSpeech(0, params, words, null,
                new SpeechOptions.Codebooks(8, -1, 1f)));
        for (final var type : SpeechOptions.Representation.values()) {
            assertThrows(IllegalArgumentException.class, () -> bridge.generateSpeech(0, params, words, null,
                    new SpeechOptions.Projected(type, 0, null)));
            assertThrows(IllegalArgumentException.class, () -> bridge.loadProjector("", type, false));
        }
        assertThrows(IllegalArgumentException.class, () -> bridge.estimateSpeechConcurrency(0, params, 1024, 2, 8, -1));
        assertDoesNotThrow(() -> bridge.freeProjector(0));
    }

    /** Rejected paths and layer counts must not trigger file access or GPU fitting. */
    @Test
    void rejectsInvalidLoadSettings() {
        assertThrows(IllegalArgumentException.class, () -> bridge.loadPromptUpsampler("a\0b", -1));
        assertThrows(IllegalArgumentException.class, () -> bridge.loadModel("unused", -2));
    }

    /** Confirms embedding validation crosses JNI as an exception. */
    @Test
    void rejectsInvalidClassifierRequests() {
        IllegalArgumentException matrixError = assertThrows(IllegalArgumentException.class,
                () -> bridge.classifyEmbeddings(new float[][] {{0.0f}, {}}));
        assertEquals("Invalid embedding matrix", matrixError.getMessage());

        float[][] embeddings = new float[1][768];
        String response = bridge.classifyEmbeddings(embeddings);
        assertTrue(response.startsWith("{"));
        assertTrue(response.contains("\"neutral\":"));
    }

    /** Confirms releasing a null model handle is safe. */
    @Test
    void nullModelHandleCanBeReleased() {
        assertDoesNotThrow(() -> bridge.freeModel(0));
    }

    /** Confirms the native bridge can read resident process memory before loading a model. */
    @Test
    void reportsResidentMemory() {
        final String os = System.getProperty("os.name");
        assumeTrue(os.startsWith("Linux") || os.startsWith("Windows") || os.startsWith("Mac"));
        assertTrue(LlamaCpp.getResidentMemoryBytes() > 0);
    }

    /** Confirms native runtime failures become Java IllegalStateExceptions. */
    @Test
    void translatesNativeRuntimeFailures() {
        bridge.setLogLevel("OFF");
        bridge.initBackend();
        String missingModel = Path.of(System.getProperty("java.io.tmpdir"),
                "llama-jni-missing-" + UUID.randomUUID() + ".gguf").toString();
        try {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> bridge.loadModel(missingModel, 0));
            assertTrue(error.getMessage().contains("Could not load model"));
        } finally {
            bridge.freeBackend();
        }
    }
}

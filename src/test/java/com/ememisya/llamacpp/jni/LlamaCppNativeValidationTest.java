package com.ememisya.llamacpp.jni;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.UUID;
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
        IllegalArgumentException modelError = assertThrows(IllegalArgumentException.class,
                () -> bridge.createContext(0, 16, 16, 16));
        assertTrue(modelError.getMessage().contains("Model is required"));

        IllegalArgumentException generationError = assertThrows(IllegalArgumentException.class,
                () -> bridge.generateChat(0, null, null, false, false, null));
        assertTrue(generationError.getMessage().contains("Model and request are required"));

        IllegalArgumentException pathError = assertThrows(IllegalArgumentException.class,
                () -> bridge.loadModel("", 0));
        assertEquals("Model path is empty", pathError.getMessage());
    }

    /** Confirms invalid context dimensions are caught before model dereference. */
    @Test
    void rejectsInvalidContextDimensions() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> bridge.createContext(1, 0, 16, 16));
        assertTrue(error.getMessage().contains("sizes must be positive"));
    }

    /** Confirms encoder, stateful generation, and token count validate inputs. */
    @Test
    void rejectsMissingStatefulInputs() {
        IllegalArgumentException encoderError = assertThrows(IllegalArgumentException.class,
                () -> bridge.encodeChat(0, null, null, false, true, false));
        assertTrue(encoderError.getMessage().contains("Model and request"));

        IllegalArgumentException generationError = assertThrows(IllegalArgumentException.class,
                () -> bridge.generateChatWithContext(1, 0, null, null, false, false, null));
        assertTrue(generationError.getMessage().contains("Model, context, and request"));

        IllegalArgumentException countError = assertThrows(IllegalArgumentException.class,
                () -> bridge.countChatTokens(0, 0, null));
        assertTrue(countError.getMessage().contains("Model, context, and request"));
    }

    /** Confirms classifier type and embedding validation cross JNI as exceptions. */
    @Test
    void rejectsInvalidClassifierRequests() {
        IllegalArgumentException typeError = assertThrows(IllegalArgumentException.class,
                () -> bridge.classifyEmbeddings("unknown-classifier", new float[][] {{0.0f}}));
        assertEquals("Unknown classifier type", typeError.getMessage());

        IllegalArgumentException matrixError = assertThrows(IllegalArgumentException.class,
                () -> bridge.classifyEmbeddings("bert-go-emotion", new float[][] {{0.0f}, {}}));
        assertEquals("Invalid embedding matrix", matrixError.getMessage());

        float[][] embeddings = new float[1][768];
        String response = bridge.classifyEmbeddings("bert-go-emotion", embeddings);
        assertTrue(response.startsWith("{"));
        assertTrue(response.contains("\"neutral\":"));
    }

    /** Confirms releasing null native handles is safe and does not throw. */
    @Test
    void nullHandlesCanBeReleased() {
        assertDoesNotThrow(() -> bridge.freeModel(0));
        assertDoesNotThrow(() -> bridge.freeContext(0));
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

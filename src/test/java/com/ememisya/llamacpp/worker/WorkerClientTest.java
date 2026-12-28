package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Real child JVMs, the bundled CPU tokenizer and a simulated native process loss. */
class WorkerClientTest {
    /** @throws Exception if a process cannot be reaped */
    @Test
    void eachSessionHasItsOwnProcessAndHandles() throws Exception {
        assumeTrue(getClass().getResource("/" + System.mapLibraryName("llama_jni")) != null);
        final String path = "src/native/llama.cpp/models/ggml-vocab-bert-bge.gguf";
        final List<ChatMessage> messages = List.of(new ChatMessage(ChatMessageRole.USER, "Hello world"));
        final Process second;
        try (var a = new WorkerClient(bytes -> { });
                var b = new WorkerClient(bytes -> { })) {
            final var firstApi = a.bridge();
            final var secondApi = b.bridge();
            final long firstHandle = firstApi.loadTokenizer(path);
            final long secondHandle = secondApi.loadTokenizer(path);
            assertTrue(firstApi.countChatTokens(firstHandle, messages) > 0);
            final Process first = (Process) ReflectionTestUtils.getField(a, "child");
            second = (Process) ReflectionTestUtils.getField(b, "child");
            assertNotEquals(first.pid(), second.pid());
            first.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            assertThrows(IllegalStateException.class, () -> firstApi.countChatTokens(firstHandle, messages));
            assertThrows(IllegalStateException.class, () -> secondApi.loadModel("missing.gguf", 0));
            assertThrows(IllegalArgumentException.class, () -> secondApi.classifyEmbeddings(new float[][] {{1}, {}}));
            assertTrue(secondApi.countChatTokens(secondHandle, messages) > 0);
            secondApi.freeModel(secondHandle);
        }
        assertFalse(second.isAlive());
    }
}

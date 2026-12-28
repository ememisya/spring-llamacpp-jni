package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.jni.NativeBridge;
import com.ememisya.llamacpp.jni.NativeMemoryException;
import com.ememisya.llamacpp.jni.SpeechOptions;
import java.io.EOFException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Both ends of the session protocol over real sockets. Only the JNI calls are simulated. */
@Timeout(value = 15, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class InferenceWorkerTest {
    /** Boundaries of the native library. */
    private final NativeBridge backend = mock(NativeBridge.class);
    /** Notifications received on the client reader thread. */
    private final List<Long> memory = new CopyOnWriteArrayList<>();
    /** Parent endpoint using production frame dispatch. */
    private final WorkerClient client = new WorkerClient(memory::add);
    /** Client-facing inference interface. */
    private final NativeBridge api = client.bridge();
    /** Records a forced exit without stopping the test JVM. */
    private final AtomicBoolean terminated = new AtomicBoolean();
    /** UTF-8 input spanning multiple code units. */
    private final List<ChatMessage> messages = List.of(new ChatMessage(ChatMessageRole.USER, "Merhaba 🌍"));
    /** Session endpoint serving the parent's requests. */
    private InferenceWorker worker;
    /** Propagates background failures to the test. */
    private FutureTask<Void> serving;

    /** @throws Exception if the loopback connection fails */
    @BeforeEach
    void connect() throws Exception {
        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final var initialized = new CountDownLatch(1);
            doAnswer(call -> {
                initialized.countDown();
                return null;
            }).when(backend).initBackend();
            client.attach(new Socket(listener.getInetAddress(), listener.getLocalPort()));
            final Socket peer = listener.accept();
            worker = new InferenceWorker(new Wire(peer), backend, () -> terminated.set(true));
            serving = new FutureTask<>(() -> {
                try (peer) {
                    worker.serve("WARN");
                } catch (final EOFException closed) {
                    // Normal shutdown when the parent closes the socket.
                }
                return null;
            });
            new Thread(serving, "test-inference-worker").start();
            assertTrue(initialized.await(5, TimeUnit.SECONDS));
        }
    }

    /** @throws Exception if worker cleanup failed */
    @AfterEach
    void disconnect() throws Exception {
        client.close();
        serving.get(5, TimeUnit.SECONDS);
        verify(backend).freeBackend();
        assertEquals(-1L, memory.get(memory.size() - 1));
    }

    /** @throws Exception on shutdown failure */
    @Test
    void releasesOnlyOutstandingHandlesBeforeClosingTheBackend() throws Exception {
        when(backend.loadModel("chat", 3)).thenReturn(101L);
        when(backend.loadTokenizer("tokenizer")).thenReturn(102L);
        when(backend.loadPromptUpsampler("prompt", -1)).thenReturn(103L);
        final var type = SpeechOptions.Representation.CONTINUOUS;
        when(backend.loadProjector("explicit", type, false)).thenReturn(104L);
        when(backend.loadProjector("retained", type, true)).thenReturn(105L);
        api.freeModel(api.loadModel("chat", 3));
        api.freeProjector(api.loadProjector("explicit", type, false));
        assertEquals(102, api.loadTokenizer("tokenizer"));
        assertEquals(103, api.loadPromptUpsampler("prompt", -1));
        assertEquals(105, api.loadProjector("retained", type, true));
        api.freeBackend();
        serving.get(5, TimeUnit.SECONDS);
        verify(backend).freeModel(101L);
        verify(backend).freeProjector(104L);
        final var lifecycle = inOrder(backend);
        lifecycle.verify(backend).setLogLevel("WARN");
        lifecycle.verify(backend).initBackend();
        verify(backend).freeModel(102L);
        verify(backend).freeModel(103L);
        verify(backend).freeProjector(105L);
        lifecycle.verify(backend).freeBackend();
        assertFalse(terminated.get());
        assertThrows(IllegalStateException.class, () -> api.loadTokenizer("again"));
    }

    /** Validate the retry information seen by the model service after serialization. */
    @Test
    void preservesTypedFailuresAndAcceptsTheNextCall() {
        when(backend.loadModel("large", 5))
                .thenThrow(new NativeMemoryException("weights"))
                .thenThrow(new OutOfMemoryError("allocation"))
                .thenThrow(new IllegalArgumentException("invalid"))
                .thenThrow(new IllegalStateException("native"))
                .thenReturn(29L);
        assertEquals("weights", assertThrows(NativeMemoryException.class, () -> api.loadModel("large", 5)).getMessage());
        assertEquals("allocation", assertThrows(NativeMemoryException.class, () -> api.loadModel("large", 5)).getMessage());
        assertEquals("invalid", assertThrows(IllegalArgumentException.class, () -> api.loadModel("large", 5)).getMessage());
        assertEquals("native", assertThrows(IllegalStateException.class, () -> api.loadModel("large", 5)).getMessage());
        assertEquals(29L, api.loadModel("large", 5));
        when(backend.encodeChat(anyLong(), any(), anyList(), anyBoolean()))
                .thenThrow(new EncoderContextLimitException(513, 512, 2048)).thenReturn("encoded");
        final var limit = assertThrows(EncoderContextLimitException.class,
                () -> api.encodeChat(29, new ChatParams(), messages, false));
        assertEquals(513, limit.getPromptTokens());
        assertEquals(512, limit.getContextSize());
        assertEquals(2048, limit.getModelContextSize());
        assertEquals("encoded", api.encodeChat(29, new ChatParams(), messages, true));
    }

    /** @throws Exception if dispatch blocks while an earlier call is still running */
    @Test
    void multiplexesStepProgressMemoryPreviewsAndSpeechWithoutMixingResults() throws Exception {
        final var started = new CountDownLatch(1);
        final var finish = new CountDownLatch(1);
        when(backend.generateChatWithPreview(anyLong(), any(), anyList(), any())).thenAnswer(call -> {
            final Consumer<byte[]> stream = call.getArgument(3);
            final List<ChatMessage> input = call.getArgument(2);
            stream.accept(input.get(0).getContent().getBytes(StandardCharsets.UTF_8));
            started.countDown();
            assertTrue(finish.await(5, TimeUnit.SECONDS));
            stream.accept(new byte[] {33});
            return "done";
        });
        final var words = new ArrayList<String>();
        final var chat = new FutureTask<>(() -> api.generateChatWithPreview(42L, new ChatParams(), messages,
                bytes -> words.add(new String(bytes, StandardCharsets.UTF_8))));
        new Thread(chat, "test-chat").start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            worker.reportMemory(5_000_000_000L);
            final var steps = new ArrayList<Integer>();
            when(backend.generateImage(any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), anyFloat(),
                    anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyFloat(), any(), anyFloat(), any(), any(),
                    any(), any(), anyInt(), anyBoolean(), anyFloat(), any(), any())).thenAnswer(call -> {
                        final IntConsumer progress = call.getArgument(24);
                        progress.accept(1);
                        progress.accept(2);
                        return call.getArgument(17, int[].class);
                    });
            final int[] pixels = {0xff001122, 0, -1};
            assertArrayEquals(pixels, api.generateImage(new byte[] {1}, null, null, new byte[] {2},
                    64, 64, 2, 1f, 16, 0, 0, 34, 2, 1f, null, 1f, null, pixels, null, null, 32768,
                    false, 1f, null, steps::add));
            assertEquals(List.of(1, 2), steps);
            assertEquals(List.of(5_000_000_000L), memory);
            when(backend.generateSpeech(anyLong(), any(), anyList(), any(), any())).thenAnswer(call -> {
                final SpeechOptions.Projected options = call.getArgument(4);
                assertArrayEquals(new byte[] {0, 42, -1}, options.speaker());
                assertEquals(271, options.projector());
                return "pcm";
            });
            assertEquals("pcm", api.generateSpeech(12, new ChatParams(), messages, null,
                    new SpeechOptions.Projected(SpeechOptions.Representation.RESIDUAL, 271, new byte[] {0, 42, -1})));
            assertFalse(chat.isDone());
        } finally {
            finish.countDown();
        }
        assertEquals("done", chat.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("Merhaba 🌍", "!"), words);
        assertFalse(terminated.get());
    }

    /** @throws Exception if cancellation is not acknowledged */
    @Test
    void interruptsOnlyTheRequestedCallAndRestoresTheCallerInterruptFlag() throws Exception {
        final var started = new CountDownLatch(1);
        final var stopped = new CountDownLatch(1);
        when(backend.countChatTokens(anyLong(), anyList())).thenAnswer(call -> {
            started.countDown();
            try {
                new CountDownLatch(1).await(5, TimeUnit.SECONDS);
                return 0;
            } catch (final InterruptedException canceled) {
                stopped.countDown();
                throw new CancellationException("canceled");
            }
        }).thenReturn(17);
        final var result = new FutureTask<>(() -> {
            final var error = assertThrows(CancellationException.class, () -> api.countChatTokens(9, messages));
            assertEquals("canceled", error.getMessage());
            assertEquals(0, stopped.getCount());
            return Thread.currentThread().isInterrupted();
        });
        final var caller = new Thread(result, "test-cancellation");
        caller.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        caller.interrupt();
        assertTrue(result.get(5, TimeUnit.SECONDS));
        assertEquals(17, api.countChatTokens(9, messages));
        assertFalse(client.isClosed());
    }

    /** A failed preview sink must not be obscured by the resulting backend cancellation. */
    @Test
    void propagatesTheOriginalCallbackFailureAfterStoppingGeneration() {
        when(backend.generateChatWithPreview(anyLong(), any(), anyList(), any())).thenAnswer(call -> {
            final Consumer<byte[]> stream = call.getArgument(3);
            stream.accept(new byte[] {1});
            try {
                new CountDownLatch(1).await(5, TimeUnit.SECONDS);
                return "unexpected";
            } catch (final InterruptedException interrupted) {
                throw new CancellationException("interrupted by callback");
            }
        });
        final var failure = new IllegalArgumentException("preview closed");
        assertSame(failure, assertThrows(IllegalArgumentException.class,
                () -> api.generateChatWithPreview(1, new ChatParams(), messages, piece -> {
                    throw failure;
                })));
        assertFalse(client.isClosed());
    }

    /** @throws Exception if a disconnected caller remains blocked */
    @Test
    void closingAWorkerReleasesAllPendingRequests() throws Exception {
        final var started = new CountDownLatch(2);
        when(backend.countChatTokens(anyLong(), anyList())).thenAnswer(call -> {
            started.countDown();
            new CountDownLatch(1).await(5, TimeUnit.SECONDS);
            return 0;
        });
        final var calls = List.of(new FutureTask<>(() -> api.countChatTokens(1, messages)),
                new FutureTask<>(() -> api.countChatTokens(2, messages)));
        calls.forEach(task -> new Thread(task, "pending-inference").start());
        assertTrue(started.await(5, TimeUnit.SECONDS));
        client.close();
        for (final var call : calls) {
            final var error = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> call.get(5, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof IllegalStateException);
            assertTrue(error.getCause().getMessage().contains("retry"));
        }
        assertTrue(client.isClosed());
    }

    /** The lifecycle facade keeps identity and control operations local. */
    @Test
    void implementsProxyIdentityWithoutLaunchingAnotherWorker() {
        api.setLogLevel("OFF");
        api.initBackend();
        assertEquals("Session JNI worker", api.toString());
        assertEquals(System.identityHashCode(api), api.hashCode());
        assertEquals(api, api);
        assertNotEquals(api, client.bridge());
    }
}

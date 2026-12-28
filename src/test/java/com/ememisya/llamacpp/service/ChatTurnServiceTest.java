package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.model.GeneratedImage;
import com.ememisya.llamacpp.config.ChatTurnProperties;
import com.ememisya.llamacpp.session.Workspace;
import com.ememisya.llamacpp.session.WorkspaceTest;
import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.jni.NativeMemoryException;
import com.ememisya.llamacpp.model.ImageProgress;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks concurrent turn admission, reconnection and expiry across browser sessions. */
class ChatTurnServiceTest extends WorkspaceTest {

    /** Controls retention independently of time spent waiting for workers. */
    private final TestClock clock = new TestClock();

    /** Shared resources owned by the current test. */
    private ChatTurnWorkers workers;

    /**
     * Creates a deployment with deterministic expiry and an initial browser session.
     *
     * @param capacity maximum number of retained turns
     * @return initial session
     */
    private ChatTurnService openSession(final int capacity) {
        workers = new ChatTurnWorkers(new ChatTurnProperties(capacity, Duration.ofSeconds(5), Duration.ofHours(1), 2),
                clock);
        return workers.chatTurnService();
    }

    /** Nested TTS workers must resolve models from the initiating user's catalog. */
    @Test
    void propagatesTheOwnerIntoEveryParallelSpeechClip() {
        final var session = openSession(1);
        final UUID id = UUID.randomUUID();
        final String speakers = session.runSpeechStream(id, 2, turns -> String.join(",",
                turns.runSpeechStreamClips(id, 3, 2, clip -> Workspace.key())));
        assertEquals("tester,tester,tester", speakers);
    }

    /** @throws Exception if a session has to wait for the other user's blocked inference */
    @Test
    void overlappingSessionsHaveIndependentInferenceQueues() throws Exception {
        final var first = openSession(2);
        final var second = workers.chatTurnService();
        final var entered = new CountDownLatch(1);
        final var release = new CompletableFuture<String>();
        final var pending = CompletableFuture.supplyAsync(() -> first.complete(UUID.randomUUID(), preview -> {
            entered.countDown();
            return release.join();
        }));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            final var image = CompletableFuture.supplyAsync(() -> second.image(UUID.randomUUID(), progress -> new GeneratedImage("image", "sky")));
            assertEquals("image", image.get(3, TimeUnit.SECONDS).imagePng());
            assertFalse(pending.isDone());
        } finally {
            release.complete("reply");
        }
        assertEquals("reply", pending.get(5, TimeUnit.SECONDS));
    }

    /** Progress must remain available to browser polls while native inference is busy. */
    @Test
    void readsLiveImageProgressWithoutWaitingForGeneration() {
        final var session = openSession(2);
        final var id = UUID.randomUUID();
        final var ready = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var progress = new ImageProgress(ImageProgress.Stage.DENOISING, 4, 12);
        assertEquals(ImageProgress.Stage.QUEUED, session.imageProgress(id).stage());
        final var pending = CompletableFuture.supplyAsync(() -> session.image(id, publish -> {
            publish.accept(progress);
            ready.countDown();
            await(release);
            return new GeneratedImage("png", "sunset");
        }));
        try {
            await(ready);
            assertEquals(progress, session.imageProgress(id));
            assertEquals(ImageProgress.Stage.QUEUED, session.imageProgress(UUID.randomUUID()).stage());
            assertFalse(pending.isDone());
        } finally {
            release.countDown();
        }
        assertEquals(new GeneratedImage("png", "sunset"), pending.join());
        assertEquals(ImageProgress.Stage.COMPLETE, session.imageProgress(id).stage());
        assertEquals(pending.join(), session.image(id, publish -> new GeneratedImage("duplicate", "new prompt")));
    }

    /** Stops workers even when an assertion interrupts a concurrent scenario. */
    @AfterEach
    void stopWorkers() {
        if (workers != null) {
            workers.shutdown();
        }
    }

    /**
     * Waits for a native worker to reach a known point in the test.
     *
     * @param latch signal from another thread
     */
    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Exercises each invalid deployment limit independently.
     *
     * @return invalid limits and durations that would prevent turn retention
     */
    private static Stream<Arguments> invalidConfiguration() {
        final Duration positive = Duration.ofSeconds(1);
        return Stream.of(Arguments.of(0, positive, positive, 1), Arguments.of(1, positive, positive, 0),
                Arguments.of(1, null, positive, 1), Arguments.of(1, Duration.ZERO, positive, 1),
                Arguments.of(1, positive.negated(), positive, 1), Arguments.of(1, positive, null, 1),
                Arguments.of(1, positive, Duration.ZERO, 1), Arguments.of(1, positive, positive.negated(), 1));
    }

    /**
     * Rejects unusable worker counts, retention periods and turn limits.
     *
     * @param maxTurns turn limit
     * @param retention cached turn lifetime
     * @param cleanup interval between expiry checks
     * @param workers worker count
     */
    @ParameterizedTest
    @MethodSource("invalidConfiguration")
    void rejectsInvalidTurnConfiguration(final int maxTurns, final Duration retention,
            final Duration cleanup, final int workers) {
        assertThrows(IllegalArgumentException.class, () -> new ChatTurnProperties(maxTurns, retention, cleanup, workers));
    }

    /** Failures remain terminal for previews, and invalid step numbers do not run. */
    @Test
    void reportsTerminalPreviewsAndRejectsNegativeSteps() {
        final var service = openSession(2);
        final UUID id = UUID.randomUUID();
        service.release(id);
        assertThrows(IllegalArgumentException.class,
                () -> service.runSpeech(id, -1, 1, () -> "should never run"));
        final var failure = new AssertionError("Worker failed");
        final var raised = assertThrows(CompletionException.class,
                () -> service.complete(id, preview -> { throw failure; }));
        assertEquals(failure, raised.getCause());
        assertEquals("", service.preview(id).text());
        assertTrue(service.preview(id).complete());
    }

    /** Idle expiry reclaims both completed results and cancellation markers. */
    @Test
    void expiresIdleTurns() {
        final var service = openSession(1);
        final UUID completed = UUID.randomUUID();
        final UUID canceled = UUID.randomUUID();
        service.complete(completed, preview -> "old answer");
        service.cancel(canceled);
        clock.advancePastRetention();
        assertEquals("new clip", service.runSpeech(canceled, 0, 1, () -> "new clip"));
        assertEquals("", service.preview(completed).text());
    }

    /**
     * Neither an early acknowledgement nor an expiry scan may discard running work.
     *
     * @throws Exception if the worker fails to finish
     */
    @Test
    void keepsActiveWorkPastItsExpiry() throws Exception {
        final var service = openSession(1);
        final UUID id = UUID.randomUUID();
        final var started = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var pending = CompletableFuture.supplyAsync(() -> service.complete(id, preview -> {
            started.countDown();
            await(release);
            return "original answer";
        }));
        await(started);
        service.release(id);
        service.expire(clock.advancePastRetention());
        assertFalse(service.preview(id).complete());
        release.countDown();
        assertEquals("original answer", pending.get(5, TimeUnit.SECONDS));
        assertEquals("original answer", service.preview(id).text());
        assertEquals("new answer", service.complete(id, preview -> "new answer"));
    }

    /** Clock controlled by the retention test. */
    private static final class TestClock extends Clock {

        /** Current test time. */
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);

        /**
         * Moves the test clock beyond the configured five-second retention period.
         *
         * @return expiry cutoff for the new time
         */
        private Instant advancePastRetention() {
            return now.updateAndGet(time -> time.plusSeconds(6)).minusSeconds(5);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    /** A terminal clip failure takes precedence over an allocation failure. */
    @Test
    void reportsTerminalClipErrorBeforeRecoverableAllocationPressure() {
        final var service = openSession(2);
        final var started = new CountDownLatch(2);
        final var terminal = new IllegalArgumentException("Malformed clip");
        final var recoverable = new ModelMemoryException(90L, "Voice", ModelMemoryException.Stage.CONTEXT, true,
                2, new NativeMemoryException("Out of memory"));
        final UUID turn = UUID.randomUUID();
        final var error = assertThrows(IllegalArgumentException.class,
                () -> service.runSpeechStreamClips(turn, 2, 2, index -> {
                    started.countDown();
                    await(started);
                    throw index == 0 ? recoverable : terminal;
                }));
        assertEquals(terminal, error);
        assertEquals(terminal, assertThrows(IllegalArgumentException.class,
                () -> service.runSpeechStreamClips(turn, 2, 1, index -> "recovered")));
    }

    /** Verifies that the browser can retry the same encoder step after a context decision. */
    @Test
    void retriesAnEncoderStepAfterContextOverflow() {
        final var service = openSession(2);
        final UUID id = UUID.randomUUID();
        assertThrows(EncoderContextLimitException.class, () -> service.run(id, "encoder", 0, () -> {
            throw new EncoderContextLimitException(70, 64, 512);
        }));
        assertEquals("embeddings", service.run(id, "encoder", 0, () -> "embeddings"));
        assertEquals("embeddings", service.run(id, "encoder", 0, () -> "should be cached"));
    }

    /**
     * A canceled turn wakes attached requests and blocks future submissions.
     *
     * @throws Exception if the requester cannot observe cancellation
     */
    @Test
    void cancelsRunningInference() throws Exception {
        final var service = openSession(2);
        final UUID id = UUID.randomUUID();
        final var started = new CountDownLatch(1);
        final var interrupted = new CountDownLatch(1);
        final var status = CompletableFuture.supplyAsync(() -> assertThrows(ResponseStatusException.class,
                () -> service.complete(id, preview -> waitForInterruption(started, interrupted))));
        await(started);
        service.cancel(id);
        await(interrupted);
        assertEquals(HttpStatus.CONFLICT, status.get(5, TimeUnit.SECONDS).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.runSpeech(id, 0, 1, () -> "should never run")).getStatusCode());
    }

    /**
     * Simulates inference that can finish only when its worker is interrupted.
     *
     * @param started signal that cancellation can begin
     * @param interrupted signal that the interrupt reached the worker
     * @return value that must be discarded
     */
    private static String waitForInterruption(final CountDownLatch started, final CountDownLatch interrupted) {
        started.countDown();
        try {
            interrupted.await();
        } catch (final InterruptedException error) {
            interrupted.countDown();
            Thread.currentThread().interrupt();
        }
        return "canceled work";
    }

    /** Regenerating audio on an existing message has no completion step to poll. */
    @Test
    void previewsStreamClipsForAudioOnlyTurns() {
        final var session = openSession(2);
        final var id = UUID.randomUUID();
        session.runSpeechStreamClips(id, 2, 1, index -> "audio");
        assertEquals(List.of(0, 1), session.preview(id).completedSpeechClips());
        assertEquals("", session.preview(id).text());
    }

    /** Only reruns failed clips after the browser has accepted a lower concurrency. */
    @Test
    void retriesSpeechAllocationFailuresAfterALowerLimit() {
        final var service = openSession(2);
        final UUID id = UUID.randomUUID();
        final var failure = new ModelMemoryException(90L, "Parler", ModelMemoryException.Stage.CONTEXT, false,
                6, new NativeMemoryException("allocation failed"));
        assertEquals("first", service.runSpeech(id, 0, 6, () -> "first"));
        assertEquals(failure, assertThrows(ModelMemoryException.class, () -> service.runSpeech(id, 1, 6, () -> {
            throw failure;
        })));
        assertEquals(failure, assertThrows(ModelMemoryException.class,
                () -> service.runSpeech(id, 1, 6, () -> "unchanged configuration must not retry")));
        assertEquals("first", service.runSpeech(id, 0, 3, () -> "should stay cached"));
        assertEquals("second", service.runSpeech(id, 1, 3, () -> "second"));
    }

    /** A stream retry keeps completed PCM and assembles the unfinished clips in source order. */
    @Test
    void keepsCompletedStreamClipsOnLowerConcurrencyRetry() {
        final var service = openSession(2);
        final UUID id = UUID.randomUUID();
        final var failure = new ModelMemoryException(90L, "Parler", ModelMemoryException.Stage.CONTEXT, false,
                3, new NativeMemoryException("allocation failed"));
        service.complete(id, preview -> "First. Second. Third.");
        assertEquals(failure, assertThrows(ModelMemoryException.class, () -> failMiddleClip(service, id, failure)));
        assertEquals(List.of(0, 2), service.preview(id).completedSpeechClips());
        assertEquals("0,1,2", service.runSpeechStream(id, 1, session ->
                String.join(",", session.runSpeechStreamClips(id, 3, 1, i -> {
                    assertEquals(1, i);
                    return "1";
                }))));
        assertEquals(List.of(0, 1, 2), service.preview(id).completedSpeechClips());
        assertEquals(List.of("0", "1", "2"), service.runSpeechStreamClips(id, 3, 1, i -> {
            throw new AssertionError("TtsStreamClip was not cached");
        }));
    }

    /**
     * Starts all clips before failing one of the three active contexts.
     *
     * @param service browser session
     * @param id current turn
     * @param failure recoverable allocation error
     */
    private static void failMiddleClip(final ChatTurnService service, final UUID id, final ModelMemoryException failure) {
        final var ready = new CountDownLatch(3);
        service.runSpeechStream(id, 3, session -> String.join(",", session.runSpeechStreamClips(id, 3, 3, index -> {
            ready.countDown();
            await(ready);
            if (index == 1) {
                throw failure;
            }
            return Integer.toString(index);
        })));
    }

    /**
     * Only one of two simultaneous sessions can reserve the final turn slot.
     *
     * @throws Exception if the clients cannot reach the admission barrier
     */
    @Test
    void admitsExactlyOneSessionAtCapacity() throws Exception {
        final var first = openSession(1);
        final var second = workers.chatTurnService();
        final var start = new CyclicBarrier(2);
        final var clients = Executors.newFixedThreadPool(2);
        try {
            final var left = clients.submit(() -> tryCompletion(first, start));
            final var right = clients.submit(() -> tryCompletion(second, start));
            assertEquals(1, left.get(5, TimeUnit.SECONDS) + right.get(5, TimeUnit.SECONDS));
        } finally {
            clients.shutdownNow();
        }
    }

    /**
     * Races another session for the same application-wide permit.
     *
     * @param service competing client
     * @param start shared start barrier
     * @return one for a completed turn or zero for a capacity rejection
     * @throws Exception if the other client does not arrive
     */
    private static int tryCompletion(final ChatTurnService service, final CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            assertEquals("reply", service.complete(UUID.randomUUID(), preview -> "reply"));
            return 1;
        } catch (final ResponseStatusException failure) {
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatusCode());
            return 0;
        }
    }

    /** Ending one session returns exactly its own turn capacity to the server. */
    @Test
    void sharesCapacityAcrossSessionsAndRejectsLateWork() {
        final var first = openSession(1);
        final var second = workers.chatTurnService();
        final UUID id = UUID.randomUUID();
        assertEquals("one", first.complete(id, preview -> "one"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> second.complete(id, preview -> "duplicate")).getStatusCode());
        first.shutdown();
        first.shutdown();
        assertEquals(HttpStatus.GONE, assertThrows(ResponseStatusException.class,
                () -> first.runSpeech(id, 0, 1, () -> "late")).getStatusCode());
        assertEquals("two", second.complete(id, preview -> "two"));
        assertThrows(ResponseStatusException.class, () -> second.complete(UUID.randomUUID(), preview -> "three"));
    }

    /** Verifies Spring binds durations and applies the configured capacity to the live service. */
    @Test
    void usesConfiguredLimitsAndDurations() {
        new ApplicationContextRunner()
                .withUserConfiguration(ChatTurnWorkers.class)
                .withPropertyValues(
                        "chat-turn.max-turns=1",
                        "chat-turn.retention=12s",
                        "chat-turn.cleanup-interval=250ms",
                        "chat-turn.speech-worker-count=3")
                .run(context -> {
                    final ChatTurnProperties settings = context.getBean(ChatTurnProperties.class);
                    assertEquals(Duration.ofSeconds(12), settings.retention());
                    assertEquals(Duration.ofMillis(250), settings.cleanupInterval());
                    assertEquals(3, settings.speechWorkerCount());

                    checkTurnLimit(context.getBean(ChatTurnWorkers.class).chatTurnService());
                });
    }

    /**
     * Checks that releasing a completed turn frees the only configured slot.
     *
     * @param service browser session with a one-turn limit
     */
    private static void checkTurnLimit(final ChatTurnService service) {
        final UUID first = UUID.randomUUID();
        final UUID second = UUID.randomUUID();
        assertEquals("one", service.complete(first, preview -> "one"));
        final ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> service.complete(second, preview -> "two"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, rejected.getStatusCode());
        service.release(first);
        assertEquals("two", service.complete(second, preview -> "two"));
    }

    /** A session that goes quiet must return its slot without another request to that session. */
    @Test
    void reclaimsCapacityOnScheduledCleanup() {
        workers = new ChatTurnWorkers(new ChatTurnProperties(1, Duration.ofSeconds(5), Duration.ofMillis(10), 1),
                clock);
        final var idle = workers.chatTurnService();
        final var next = workers.chatTurnService();
        final UUID id = UUID.randomUUID();
        assertEquals("old", idle.complete(id, preview -> "old"));
        clock.advancePastRetention();

        // Reading a preview does not trigger expiry. Only the scheduler can remove this turn.
        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertEquals("", idle.preview(id).text()));
        assertEquals("new", next.complete(id, preview -> "new"));
    }

    /** Shutdown retires live sessions and stops admission of new ones. */
    @Test
    void refusesSessionsAfterWorkerShutdown() {
        final var session = openSession(1);
        final UUID id = UUID.randomUUID();
        session.complete(id, preview -> "answer");
        workers.shutdown();
        session.cancel(id);
        assertFalse(session.preview(id).complete());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                workers::chatTurnService).getStatusCode());
    }

    /** Reading a missing clip must never allocate a turn or start work. */
    @Test
    void reportsUnsubmittedSpeechClips() {
        final var service = openSession(1);
        final UUID id = UUID.randomUUID();
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.speechResult(UUID.randomUUID(), 0)).getStatusCode());
        service.runSpeech(id, 0, 1, () -> "first");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.speechResult(id, 1)).getStatusCode());
        assertEquals("first", service.speechResult(id, 0));
    }

    /** A browser can only discover clips that have finished rendering. */
    @Test
    void omitsInFlightClipsFromPreview() {
        final var service = openSession(1);
        final UUID id = UUID.randomUUID();
        service.complete(id, preview -> "One. Two.");
        service.runSpeechStreamClips(id, 2, 1, index -> {
            if (index == 1) {
                assertEquals(List.of(0), service.preview(id).completedSpeechClips());
            }
            return "audio";
        });
        assertEquals(List.of(0, 1), service.preview(id).completedSpeechClips());
    }
}

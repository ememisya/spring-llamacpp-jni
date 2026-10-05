package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.config.ChatTurnProperties;
import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.jni.NativeMemoryException;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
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

/** Checks deployment overrides for the in-memory turn cache. */
class ChatTurnServiceTest {

    /** @return invalid limits and durations that would prevent turn retention */
    private static Stream<Arguments> invalidConfiguration() {
        final Duration positive = Duration.ofSeconds(1);
        return Stream.of(Arguments.of(0, positive, positive, 1), Arguments.of(1, positive, positive, 0),
                Arguments.of(1, null, positive, 1), Arguments.of(1, Duration.ZERO, positive, 1),
                Arguments.of(1, positive.negated(), positive, 1), Arguments.of(1, positive, null, 1),
                Arguments.of(1, positive, Duration.ZERO, 1), Arguments.of(1, positive, positive.negated(), 1));
    }

    /**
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
        final var service = new ChatTurnService(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final UUID id = UUID.randomUUID();
        try {
            service.release(id);
            assertThrows(IllegalArgumentException.class,
                    () -> service.runSpeech(id, -1, 1, () -> "should never run"));
            final var failure = new AssertionError("Worker failed");
            final var raised = assertThrows(CompletionException.class,
                    () -> service.complete(id, preview -> { throw failure; }));
            assertEquals(failure, raised.getCause());
            assertEquals("", service.preview(id).text());
            assertTrue(service.preview(id).complete());
        } finally {
            service.shutdown();
        }
    }

    /** @throws Exception if an active turn cannot be reattached after its nominal expiry */
    @Test
    void expiresCompletedAndCanceledTurnsButKeepsActiveWork() throws Exception {
        final var clock = new TestClock();
        final var service = new ChatTurnService(
                new ChatTurnProperties(3, Duration.ofSeconds(5), Duration.ofHours(1), 1), clock);
        final UUID completed = UUID.randomUUID();
        final UUID canceled = UUID.randomUUID();
        final UUID ongoing = UUID.randomUUID();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        try {
            service.complete(completed, preview -> "old answer");
            service.cancel(canceled);
            final var pending = CompletableFuture.supplyAsync(() -> service.complete(ongoing, preview -> {
                started.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
                return "original answer";
            }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            service.release(ongoing);
            clock.now.set(clock.instant().plusSeconds(6));
            assertEquals("new answer", service.runSpeech(completed, 0, 1, () -> "new answer"));
            assertEquals("new clip", service.runSpeech(canceled, 0, 1, () -> "new clip"));
            assertFalse(service.preview(ongoing).complete());
            release.countDown();
            assertEquals("original answer", pending.get(5, TimeUnit.SECONDS));
            assertEquals("original answer", service.preview(ongoing).text());
            assertEquals("new answer", service.complete(ongoing, preview -> "new answer"));
        } finally {
            release.countDown();
            service.shutdown();
        }
    }

    /** Clock controlled by the retention test. */
    private static final class TestClock extends Clock {

        /** Current test time. */
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);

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
        final var service = new ChatTurnService(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 2));
        final var started = new CountDownLatch(2);
        final var terminal = new IllegalArgumentException("Malformed clip");
        final var recoverable = new ModelMemoryException(90L, "Voice", ModelMemoryException.Stage.CONTEXT, true,
                2, new NativeMemoryException("Out of memory"));
        try {
            final UUID turn = UUID.randomUUID();
            final var error = assertThrows(IllegalArgumentException.class,
                    () -> service.runSpeechStreamClips(turn, 2, 2, index -> {
                        started.countDown();
                        try {
                            assertTrue(started.await(5, TimeUnit.SECONDS));
                        } catch (final InterruptedException failure) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(failure);
                        }
                        throw index == 0 ? recoverable : terminal;
                    }));
            assertEquals(terminal, error);
            assertEquals(terminal, assertThrows(IllegalArgumentException.class,
                    () -> service.runSpeechStreamClips(turn, 2, 1, index -> "recovered")));
        } finally {
            service.shutdown();
        }
    }

    /** Verifies that the browser can retry the same encoder step after a context decision. */
    @Test
    void retriesAnEncoderStepAfterContextOverflow() {
        final ChatTurnService service = new ChatTurnService(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final UUID id = UUID.randomUUID();
        try {
            assertThrows(EncoderContextLimitException.class, () -> service.run(id, "encoder", 0, () -> {
                throw new EncoderContextLimitException(70, 64, 512);
            }));
            assertEquals("embeddings", service.run(id, "encoder", 0, () -> "embeddings"));
            assertEquals("embeddings", service.run(id, "encoder", 0, () -> "should be cached"));
        } finally {
            service.shutdown();
        }
    }

    /** @throws Exception if a worker or requester fails to observe cancellation */
    @Test
    void interruptsRunningWorkAndRejectsFurtherSteps() throws Exception {
        final ChatTurnService service = new ChatTurnService(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final UUID id = UUID.randomUUID();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch interrupted = new CountDownLatch(1);
        try {
            final var status = CompletableFuture.supplyAsync(() -> assertThrows(ResponseStatusException.class,
                    () -> service.complete(id, preview -> {
                        started.countDown();
                        try {
                            interrupted.await();
                        } catch (final InterruptedException error) {
                            interrupted.countDown();
                            Thread.currentThread().interrupt();
                        }
                        return "canceled work";
                    })));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            service.cancel(id);
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertEquals(HttpStatus.CONFLICT, status.get(5, TimeUnit.SECONDS).getStatusCode());
            assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                    () -> service.runSpeech(id, 0, 1, () -> "should never run")).getStatusCode());
        } finally {
            service.shutdown();
        }
    }

    /** Only reruns failed clips after the browser has accepted a lower concurrency. */
    @Test
    void retriesSpeechAllocationFailuresAfterALowerLimit() {
        final ChatTurnService service = new ChatTurnService(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final UUID id = UUID.randomUUID();
        final var failure = new ModelMemoryException(90L, "Parler", ModelMemoryException.Stage.CONTEXT, false,
                6, new NativeMemoryException("allocation failed"));
        try {
            assertEquals("first", service.runSpeech(id, 0, 6, () -> "first"));
            assertEquals(failure, assertThrows(ModelMemoryException.class, () -> service.runSpeech(id, 1, 6, () -> {
                throw failure;
            })));
            assertEquals(failure, assertThrows(ModelMemoryException.class,
                    () -> service.runSpeech(id, 1, 6, () -> "unchanged configuration must not retry")));
            assertEquals("first", service.runSpeech(id, 0, 3, () -> "should stay cached"));
            assertEquals("second", service.runSpeech(id, 1, 3, () -> "second"));
        } finally {
            service.shutdown();
        }
    }

    /** A stream retry keeps completed PCM and assembles the unfinished clips in source order. */
    @Test
    void keepsCompletedStreamClipsOnLowerConcurrencyRetry() {
        final ChatTurnService service = new ChatTurnService(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final UUID id = UUID.randomUUID();
        final var failure = new ModelMemoryException(90L, "Parler", ModelMemoryException.Stage.CONTEXT, false,
                3, new NativeMemoryException("allocation failed"));
        final CountDownLatch ready = new CountDownLatch(3);
        try {
            service.complete(id, preview -> "First. Second. Third.");
            assertEquals(failure, assertThrows(ModelMemoryException.class, () ->
                    service.runSpeechStream(id, 3, () -> String.join(",", service.runSpeechStreamClips(id, 3, 3, i -> {
                        ready.countDown();
                        try {
                            assertTrue(ready.await(5, TimeUnit.SECONDS));
                        } catch (final InterruptedException error) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(error);
                        }
                        if (i == 1) {
                            throw failure;
                        }
                        return Integer.toString(i);
                    })))));
            assertEquals(List.of(0, 2), service.preview(id).completedSpeechClips());
            assertEquals("0,1,2", service.runSpeechStream(id, 1, () ->
                    String.join(",", service.runSpeechStreamClips(id, 3, 1, i -> {
                        assertEquals(1, i);
                        return "1";
                    }))));
            assertEquals(List.of(0, 1, 2), service.preview(id).completedSpeechClips());
            assertEquals(List.of("0", "1", "2"), service.runSpeechStreamClips(id, 3, 1, i -> {
                throw new AssertionError("TtsStreamClip was not cached");
            }));
        } finally {
            service.shutdown();
        }
    }

    /** Verifies Spring binds durations and applies the configured capacity to the live service. */
    @Test
    void usesConfiguredLimitsAndDurations() {
        new ApplicationContextRunner()
                .withUserConfiguration(ChatTurnService.class)
                .withPropertyValues(
                        "chat-turn.max-turns=1",
                        "chat-turn.retention=12s",
                        "chat-turn.cleanup-interval=250ms",
                        "chat-turn.speech-worker-count=3")
                .run(context -> {
                    final ChatTurnService service = context.getBean(ChatTurnService.class);
                    final ChatTurnProperties settings = context.getBean(ChatTurnProperties.class);
                    assertEquals(Duration.ofSeconds(12), settings.retention());
                    assertEquals(Duration.ofMillis(250), settings.cleanupInterval());
                    assertEquals(3, settings.speechWorkerCount());

                    final UUID first = UUID.randomUUID();
                    final UUID second = UUID.randomUUID();
                    assertEquals("one", service.complete(first, preview -> "one"));
                    final ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                            () -> service.complete(second, preview -> "two"));
                    assertEquals(HttpStatus.SERVICE_UNAVAILABLE, rejected.getStatusCode());
                    service.release(first);
                    assertEquals("two", service.complete(second, preview -> "two"));
                });
    }
}

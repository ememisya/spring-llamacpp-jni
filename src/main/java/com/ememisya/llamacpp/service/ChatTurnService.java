package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.config.ChatTurnProperties;
import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.model.ChatTurnPreview;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Keeps a browser turn's native work alive across HTTP disconnects. Results live only in memory. */
@Service
@EnableConfigurationProperties(ChatTurnProperties.class)
public class ChatTurnService {

    /** The single text generation step in each turn. */
    private static final Step COMPLETION = new Step("completion", 0);

    /** Per-clip results retained during stream assembly. */
    private static final String STREAM_CLIP = "speech-stream-clip";

    /** Independent speech clip steps, shared by synchronous and admitted requests. */
    private static final String SPEECH_CLIP = "speech";

    /** No speech concurrency decision applies to this step. */
    private static final int NO_SPEECH_RETRY = 0;

    /** Identifies the application instance that owns this in-memory turn cache. */
    private final UUID serverId = UUID.randomUUID();

    /** Configured limits and timing for resumable chat turns. */
    private final ChatTurnProperties properties;

    /** Wall clock for the last access and expiry timestamps. */
    private final Clock clock;

    /** Serializes text and encoder steps and expires orphaned results. */
    private final ScheduledExecutorService worker;

    /** Runs independent speech clips while preserving their turn and step IDs. */
    private final ExecutorService speechWorkers;

    /** Turn cache guarded by this service's monitor. */
    private final Map<UUID, Turn> turns = new HashMap<>();

    /** Recently canceled turns, including requests still in transit. */
    private final Map<UUID, Instant> canceled = new HashMap<>();

    /**
     * Keys a step within a turn.
     * @param operation inference operation
     * @param index position within operations that repeat, such as speech generation
     */
    private record Step(String operation, int index) {
    }

    /**
     * Shares the result with HTTP callers and retains the interruptible worker handle.
     *
     * @param result shared response
     * @param admitted signals when a clip has acquired a speech context
     * @param task worker that computes the response
     */
    private record Work(CompletableFuture<String> result, CompletableFuture<Void> admitted, Future<?> task) {
    }

    /** An active turn and the response of each step it has started. */
    private static final class Turn {
        /** Results of the submitted steps, including those still running. */
        private final Map<Step, Work> steps = new HashMap<>();

        /** Native token pieces, which can split a UTF-8 character across tokens. */
        private final ByteArrayOutputStream preview = new ByteArrayOutputStream();

        /** Last time a client attached to the turn. */
        private Instant lastAccess;
    }

    /**
     * Starts periodic cleanup for turns abandoned by the browser.
     *
     * @param properties configured limits, durations, and worker count
     */
    @Autowired
    public ChatTurnService(final ChatTurnProperties properties) {
        this(properties, Clock.systemUTC());
    }

    /**
     * @param properties configured limits, durations, and worker count
     * @param clock time used to calculate turn expiry
     */
    ChatTurnService(final ChatTurnProperties properties, final Clock clock) {
        this.properties = properties;
        this.clock = clock;
        final long cleanupInterval = properties.cleanupInterval().toNanos();
        worker = Executors.newSingleThreadScheduledExecutor();
        speechWorkers = new ThreadPoolExecutor(properties.speechWorkerCount(), Integer.MAX_VALUE,
                60, TimeUnit.SECONDS, new SynchronousQueue<>());
        worker.scheduleAtFixedRate(this::expire, cleanupInterval, cleanupInterval, TimeUnit.NANOSECONDS);
    }

    /** @return ID advertised to browsers when they fetch connection settings */
    public UUID getServerId() {
        return serverId;
    }

    /**
     * @param expected instance ID supplied by the browser
     */
    public void requireServer(final UUID expected) {
        if (!serverId.equals(expected)) {
            throw new ResponseStatusException(HttpStatus.GONE, "The backend restarted during this chat turn");
        }
    }

    /**
     * Starts a native step or waits for the step that the browser already submitted.
     *
     * @param id turn ID supplied by the browser
     * @param operation endpoint operation
     * @param index step index within the operation
     * @param inference native operation to run once
     * @return step output
     */
    public String run(final UUID id, final String operation, final int index, final Supplier<String> inference) {
        return run(id, operation, index, inference, worker, NO_SPEECH_RETRY);
    }

    /**
     * Starts or rejoins one of the clips generated concurrently for a turn.
     *
     * @param id browser turn ID
     * @param index position of the clip in the reply
     * @param concurrentContexts requested concurrency, which may be lowered after an allocation failure
     * @param inference speech generation for this clip
     * @return base64 PCM for the clip
     */
    public String runSpeech(final UUID id, final int index, final int concurrentContexts,
            final Supplier<String> inference) {
        return run(id, SPEECH_CLIP, index, inference, speechWorkers, concurrentContexts);
    }

    /**
     * @param id browser turn ID
     * @param index position of the clip
     * @param concurrentContexts requested speech concurrency
     * @param inference synthesis that signals when a context is acquired
     */
    public void admitSpeech(final UUID id, final int index, final int concurrentContexts,
            final Function<Runnable, String> inference) {
        await(getOrStart(id, new Step(SPEECH_CLIP, index), (turn, admitted) -> inference.apply(admitted),
                speechWorkers, concurrentContexts).admitted());
    }

    /**
     * @param id browser turn ID
     * @param index position of the admitted clip
     * @return base64 PCM for the clip
     */
    public String speechResult(final UUID id, final int index) {
        return await(findSpeechResult(id, index));
    }

    /** @param id browser turn ID
     * @param index position of the admitted clip
     * @return shared result of the admitted clip */
    private synchronized CompletableFuture<String> findSpeechResult(final UUID id, final int index) {
        if (canceled.containsKey(id)) {
            throw canceledTurn();
        }
        final Turn turn = turns.get(id);
        final Work work = turn == null ? null : turn.steps.get(new Step(SPEECH_CLIP, index));
        if (work == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Speech clip was not submitted");
        }
        turn.lastAccess = clock.instant();
        return work.result();
    }

    /**
     * @param id browser turn ID
     * @param concurrentContexts concurrency selected for the stream
     * @param inference synthesis and assembly of the whole reply
     * @return base64 WAV
     */
    public String runSpeechStream(final UUID id, final int concurrentContexts, final Supplier<String> inference) {
        return run(id, "speech-stream", 0, inference, speechWorkers, concurrentContexts);
    }

    /**
     * @param id browser turn ID
     * @param clipCount number of ordered clips
     * @param concurrency parallel clip limit
     * @param render renders an individual clip
     * @return base64 PCM clips in playback order
     */
    public List<String> runSpeechStreamClips(final UUID id, final int clipCount, final int concurrency,
            final IntFunction<String> render) {
        final String[] audio = new String[clipCount];
        final AtomicInteger next = new AtomicInteger();
        final var failures = new ConcurrentLinkedQueue<RuntimeException>();
        final CompletableFuture<?>[] workers = new CompletableFuture<?>[Math.min(clipCount, concurrency)];
        for (int i = 0; i < workers.length; i++) {
            workers[i] = CompletableFuture.runAsync(() -> {
                try {
                    while (failures.isEmpty() && !Thread.currentThread().isInterrupted()) {
                        final int clip = next.getAndIncrement();
                        if (clip >= clipCount) {
                            return;
                        }
                        audio[clip] = run(id, STREAM_CLIP, clip, () -> render.apply(clip),
                                speechWorkers, concurrency);
                    }
                } catch (final RuntimeException error) {
                    failures.add(error);
                }
            }, speechWorkers);
        }
        // Drain active contexts before the browser can retry at lower concurrency.
        await(CompletableFuture.allOf(workers));
        failures.stream().min(Comparator.comparingInt(ChatTurnService::retryBelow))
                .ifPresent(error -> { throw error; });
        return Arrays.asList(audio);
    }

    /** @param error clip failure
     * @return concurrency threshold, with nonrecoverable failures taking precedence */
    private static int retryBelow(final RuntimeException error) {
        return error instanceof ModelMemoryException memory ? memory.getConcurrentSpeechContexts() : 0;
    }

    /**
     * Submits the step to its executor.
     *
     * @param id browser turn ID
     * @param operation endpoint operation
     * @param index step index
     * @param inference work for the step
     * @param executor worker for attached steps
     * @param concurrentContexts new speech concurrency, or zero for other operations
     * @return step output
     */
    private String run(final UUID id, final String operation, final int index,
            final Supplier<String> inference, final ExecutorService executor, final int concurrentContexts) {
        return await(getOrStart(id, new Step(operation, index), (turn, admitted) -> inference.get(),
                executor, concurrentContexts).result());
    }

    /**
     * Starts or rejoins text generation, collecting token pieces for the preview.
     *
     * @param id browser turn ID
     * @param inference native operation receiving the token-piece consumer
     * @return completed response
     */
    public String complete(final UUID id, final Function<Consumer<byte[]>, String> inference) {
        return await(getOrStart(id, COMPLETION, (turn, admitted) -> inference.apply(turn.preview::writeBytes), worker,
                NO_SPEECH_RETRY).result());
    }

    /**
     * Reads a preview without waiting for inference to finish.
     *
     * @param id browser turn ID
     * @return preview, which is empty until the completion starts
     */
    public synchronized ChatTurnPreview preview(final UUID id) {
        final Turn turn = turns.get(id);
        final var work = turn == null ? null : turn.steps.get(COMPLETION);
        if (work == null) {
            return new ChatTurnPreview("", canceled.containsKey(id), List.of());
        }
        final var completion = work.result();
        if (completion.isDone()) {
            final var finished = turn.steps.entrySet().stream()
                    .filter(entry -> STREAM_CLIP.equals(entry.getKey().operation()))
                    .filter(entry -> entry.getValue().result().isDone()
                            && !entry.getValue().result().isCompletedExceptionally())
                    .map(entry -> entry.getKey().index()).sorted().toList();
            return new ChatTurnPreview(completion.isCompletedExceptionally() ? "" : completion.join(), true, finished);
        }
        final byte[] bytes = turn.preview.toByteArray();
        final CharBuffer text = CharBuffer.allocate(bytes.length);
        StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes), text, false);
        return new ChatTurnPreview(text.flip().toString(), false, List.of());
    }

    /**
     * @param <T> output type
     * @param result shared step result
     * @return completed output with native exceptions propagated to the controller
     */
    private static <T> T await(final CompletableFuture<T> result) {
        try {
            return result.join();
        } catch (final CompletionException error) {
            if (error.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw error;
        }
    }

    /**
     * Releases the cached results after the browser has recorded the reply.
     *
     * @param id acknowledged turn
     */
    public synchronized void release(final UUID id) {
        final Turn turn = turns.get(id);
        if (turn != null && finished(turn)) {
            turns.remove(id);
        }
    }

    /**
     * Interrupts work and rejects late requests for the same browser turn.
     *
     * @param id canceled turn
     */
    public synchronized void cancel(final UUID id) {
        expire();
        canceled.put(id, clock.instant());
        final Turn turn = turns.remove(id);
        if (turn != null) {
            interrupt(turn);
        }
    }

    /** @param turn cached turn whose workers should stop */
    private static void interrupt(final Turn turn) {
        turn.steps.values().forEach(work -> {
            work.result().completeExceptionally(canceledTurn());
            work.admitted().completeExceptionally(canceledTurn());
            work.task().cancel(true);
        });
    }

    /** @return failure for a canceled turn */
    private static ResponseStatusException canceledTurn() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Chat generation was canceled");
    }

    /**
     * Atomically resolves a step without holding the cache lock during inference.
     *
     * @param id turn ID
     * @param step step to resolve
     * @param inference operation to run when the step is new
     * @param executor worker for the step
     * @param concurrentContexts requested speech concurrency, or zero for other operations
     * @return shared step work
     */
    private synchronized Work getOrStart(final UUID id, final Step step,
            final BiFunction<Turn, Runnable, String> inference, final ExecutorService executor,
            final int concurrentContexts) {
        if (step.index() < 0) {
            throw new IllegalArgumentException("Chat turn step must be nonnegative");
        }
        expire();
        if (canceled.containsKey(id)) {
            throw canceledTurn();
        }
        final Turn turn = turns.computeIfAbsent(id, key -> {
            if (turns.size() >= properties.maxTurns()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Too many active chat turns");
            }
            return new Turn();
        });
        turn.lastAccess = clock.instant();
        final Work cached = turn.steps.get(step);
        if (concurrentContexts > 0 && cached != null && canRetrySpeech(cached.result(), concurrentContexts)) {
            turn.steps.remove(step);
        }
        return turn.steps.computeIfAbsent(step, key -> {
            final CompletableFuture<String> result = new CompletableFuture<>();
            final CompletableFuture<Void> admitted = new CompletableFuture<>();
            return new Work(result, admitted, executor.submit(() -> {
                try {
                    result.complete(inference.apply(turn, () -> admitted.complete(null)));
                    admitted.complete(null);
                } catch (final EncoderContextLimitException | SpeechCapacityException error) {
                    synchronized (this) {
                        turn.steps.remove(step);
                        result.completeExceptionally(error);
                        admitted.completeExceptionally(error);
                    }
                } catch (final Throwable error) {
                    result.completeExceptionally(error);
                    admitted.completeExceptionally(error);
                }
            }));
        });
    }

    /**
     * @param result cached result for a clip
     * @param requested concurrency on the new request
     * @return whether a user lowered concurrency after a recoverable speech allocation failure
     */
    private static boolean canRetrySpeech(final CompletableFuture<String> result, final int requested) {
        if (!result.isCompletedExceptionally()) {
            return false;
        }
        final Throwable failure = result.handle((value, error) -> error).join();
        return failure instanceof ModelMemoryException memory && requested < memory.getConcurrentSpeechContexts();
    }

    /** Expires idle turns after all their submitted steps have finished. */
    private synchronized void expire() {
        final Instant cutoff = clock.instant().minus(properties.retention());
        turns.values().removeIf(turn -> turn.lastAccess.isBefore(cutoff) && finished(turn));
        canceled.values().removeIf(time -> time.isBefore(cutoff));
    }

    /** @param turn cached turn
     * @return whether it has any work still running or queued */
    private static boolean finished(final Turn turn) {
        return turn.steps.values().stream().allMatch(work -> work.result().isDone());
    }

    /** Stops background work during application shutdown. */
    @PreDestroy
    public synchronized void shutdown() {
        turns.values().forEach(ChatTurnService::interrupt);
        turns.clear();
        worker.shutdownNow();
        speechWorkers.shutdownNow();
    }
}

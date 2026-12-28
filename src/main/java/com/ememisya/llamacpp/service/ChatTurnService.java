package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.model.GeneratedImage;
import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.model.ChatTurnPreview;
import com.ememisya.llamacpp.model.ImageProgress;
import com.ememisya.llamacpp.session.Workspace;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Retains inference results for one HTTP session across disconnects.
 * The session monitor guards admission, expiry and cancellation together.
 * Preview readers take concurrent snapshots without blocking submissions.
 */
public class ChatTurnService {

    /** The single text generation step in each turn. */
    private static final Step COMPLETION = new Step("completion", 0);

    /** The image result shared by reconnecting clients. */
    private static final Step IMAGE = new Step("image", 0);

    /** Per-clip results retained during stream assembly. */
    private static final String STREAM_CLIP = "speech-stream-clip";

    /** Independent speech clip steps, shared by synchronous and admitted requests. */
    private static final String SPEECH_CLIP = "speech";

    /** No speech concurrency decision applies to this step. */
    private static final int NO_SPEECH_RETRY = 0;

    /** Only serialize inference within one workspace. */
    private final ExecutorService serial = Executors.newSingleThreadExecutor();

    /** Speech workers and total retained turn capacity. */
    private final ChatTurnWorkers workers;

    /** Time source for client activity. */
    private final Clock clock;

    /** Idle lifetime of completed turns and cancellation markers. */
    private final Duration retention;

    /** Active turns in this session, including completed results awaiting acknowledgement. */
    private final Map<UUID, Turn> turns = new ConcurrentHashMap<>();

    /** Recently canceled turns, including requests still in transit. */
    private final Map<UUID, Instant> canceled = new ConcurrentHashMap<>();

    /** Prevents late stream workers from recreating state after session destruction. */
    private boolean closed;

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
    private record Work(CompletableFuture<?> result, CompletableFuture<Void> admitted, Future<?> task) {
    }

    /** An active turn and the response of each step it has started. */
    private static final class Turn {
        /** Results of the submitted steps, including those still running. */
        private final Map<Step, Work> steps = new ConcurrentHashMap<>();

        /** Native token pieces, which can split a UTF-8 character across tokens. */
        private final ByteArrayOutputStream preview = new ByteArrayOutputStream();

        /** Published by the image worker for concurrent progress readers. */
        private volatile ImageProgress imageProgress = new ImageProgress(ImageProgress.Stage.QUEUED);

        /** Last time a client attached to the turn. */
        private Instant lastAccess;
    }

    /**
     * Creates an empty turn cache for a new browser session.
     *
     * @param workers shared executors and capacity
     * @param clock time source for idle expiry
     * @param retention lifetime of idle results
     */
    ChatTurnService(final ChatTurnWorkers workers, final Clock clock, final Duration retention) {
        this.workers = workers;
        this.clock = clock;
        this.retention = retention;
    }

    /**
     * Identifies the application instance serving this browser session.
     *
     * @return ID advertised to browsers when they fetch connection settings
     */
    public UUID getServerId() {
        return workers.serverId;
    }

    /**
     * Rejects requests carrying an identity from a previous application instance.
     *
     * @param expected instance ID supplied by the browser
     */
    public void requireServer(final UUID expected) {
        if (!workers.serverId.equals(expected)) {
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
        return run(id, operation, index, inference, serial, NO_SPEECH_RETRY);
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
        return run(id, SPEECH_CLIP, index, inference, workers.speech, concurrentContexts);
    }

    /**
     * Waits for admission while allowing the clip to finish in the background.
     *
     * @param id browser turn ID
     * @param index position of the clip
     * @param concurrentContexts requested speech concurrency
     * @param inference synthesis that signals when a context is acquired
     */
    public void admitSpeech(final UUID id, final int index, final int concurrentContexts,
            final Function<Runnable, String> inference) {
        await(attach(id, new Step(SPEECH_CLIP, index), (turn, admitted) -> inference.apply(admitted),
                workers.speech, concurrentContexts).admitted());
    }

    /**
     * Joins a submitted clip without starting another inference.
     *
     * @param id browser turn ID
     * @param index position of the admitted clip
     * @return base64 PCM for the clip
     */
    public String speechResult(final UUID id, final int index) {
        // Never hold the session monitor while a clip is still rendering.
        return (String) await(findSpeechResult(id, index));
    }

    /**
     * Looks up the shared future while holding the session monitor.
     *
     * @param id browser turn ID
     * @param index position of the admitted clip
     * @return shared result of the admitted clip
     */
    private synchronized CompletableFuture<?> findSpeechResult(final UUID id, final int index) {
        requireActiveSession(id);
        final Turn turn = turns.get(id);
        final Work work = turn == null ? null : turn.steps.get(new Step(SPEECH_CLIP, index));
        if (work == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Speech clip was not submitted");
        }
        turn.lastAccess = clock.instant();
        return work.result();
    }

    /**
     * Shares one stream assembly across reconnects and lower-concurrency retries.
     *
     * @param id browser turn ID
     * @param concurrentContexts concurrency selected for the stream
     * @param inference synthesis and assembly of the whole reply
     * @return base64 WAV
     */
    public String runSpeechStream(final UUID id, final int concurrentContexts,
            final Function<ChatTurnService, String> inference) {
        // Nested clips must share this turn cache, including during a browser transfer.
        return run(id, "speech-stream", 0, () -> inference.apply(this), workers.speech, concurrentContexts);
    }

    /**
     * Runs independent clip workers up to the requested concurrency.
     *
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
        final CompletableFuture<?>[] tasks = new CompletableFuture<?>[Math.min(clipCount, concurrency)];
        final IntFunction<String> clip = index -> run(id, STREAM_CLIP, index,
                () -> render.apply(index), workers.speech, concurrency);
        Arrays.setAll(tasks, i -> CompletableFuture.runAsync(
                Workspace.wrap(() -> renderClips(audio, next, clip, failures)), workers.speech));

        // Drain active contexts before the browser can retry at lower concurrency.
        await(CompletableFuture.allOf(tasks));
        failures.stream().min(Comparator.comparingInt(ChatTurnService::retryBelow))
                .ifPresent(error -> { throw error; });
        return Arrays.asList(audio);
    }

    /**
     * Claims each clip once and stores the result at its playback position.
     *
     * @param audio ordered output slots
     * @param next next unclaimed clip index
     * @param render cached clip operation
     * @param failures errors that stop further submissions
     */
    private static void renderClips(final String[] audio, final AtomicInteger next, final IntFunction<String> render,
            final ConcurrentLinkedQueue<RuntimeException> failures) {
        try {
            while (failures.isEmpty() && !Thread.currentThread().isInterrupted()) {
                final int index = next.getAndIncrement();
                if (index >= audio.length) {
                    return;
                }
                audio[index] = render.apply(index);
            }
        } catch (final RuntimeException error) {
            failures.add(error);
        }
    }

    /**
     * Ranks stream failures by the smallest concurrency that could help.
     *
     * @param error clip failure
     * @return concurrency threshold, with nonrecoverable failures taking precedence
     */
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
        return (String) await(attach(id, new Step(operation, index), (turn, admitted) -> inference.get(),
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
        return (String) await(attach(id, COMPLETION, (turn, admitted) -> inference.apply(turn.preview::writeBytes),
                serial, NO_SPEECH_RETRY).result());
    }

    /**
     * Runs one image generation per turn, retaining progress across reconnects.
     * @param id browser turn ID
     * @param inference image operation receiving the progress consumer
     * @return generated PNG
     */
    public GeneratedImage image(final UUID id, final Function<Consumer<ImageProgress>, GeneratedImage> inference) {
        return (GeneratedImage) await(attach(id, IMAGE, (turn, admitted) -> inference.apply(update -> turn.imageProgress = update),
                serial, NO_SPEECH_RETRY).result());
    }

    /**
     * Reads the last published stage without taking the inference lock.
     * @param id browser turn ID
     * @return the current stage, including when the poll arrives before the upload
     */
    public ImageProgress imageProgress(final UUID id) {
        final Turn turn = turns.get(id);
        if (turn == null) {
            return new ImageProgress(ImageProgress.Stage.QUEUED);
        }
        final Work work = turn.steps.get(IMAGE);
        return work != null && work.result().isDone()
                ? new ImageProgress(ImageProgress.Stage.COMPLETE) : turn.imageProgress;
    }

    /**
     * Reads a preview without waiting for inference to finish.
     *
     * @param id browser turn ID
     * @return preview, which is empty until the completion starts
     */
    public ChatTurnPreview preview(final UUID id) {
        final Turn turn = turns.get(id);
        final var work = turn == null ? null : turn.steps.get(COMPLETION);
        if (work == null) {
            return new ChatTurnPreview("", canceled.containsKey(id), turn == null ? List.of() : completedClips(turn));
        }
        final var completion = work.result();
        if (!completion.isDone()) {
            // ByteArrayOutputStream copies under the same lock used to append token bytes.
            return new ChatTurnPreview(decodePreview(turn.preview.toByteArray()), false, List.of());
        }
        final String text = completion.isCompletedExceptionally() ? "" : (String) completion.join();
        return new ChatTurnPreview(text, true, completedClips(turn));
    }

    /**
     * Reports only successful stream clips, in playback order.
     *
     * @param turn active turn
     * @return indexes ready for playback
     */
    private static List<Integer> completedClips(final Turn turn) {
        return turn.steps.entrySet().stream()
                .filter(entry -> STREAM_CLIP.equals(entry.getKey().operation()))
                .filter(entry -> entry.getValue().result().isDone()
                        && !entry.getValue().result().isCompletedExceptionally())
                .map(entry -> entry.getKey().index()).sorted().toList();
    }

    /**
     * Leaves a partial UTF-8 code point for the next preview.
     *
     * @param bytes token pieces received so far
     * @return complete characters
     */
    private static String decodePreview(final byte[] bytes) {
        final CharBuffer text = CharBuffer.allocate(bytes.length);
        StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes), text, false);
        return text.flip().toString();
    }

    /**
     * Propagates native runtime failures through the shared response future.
     *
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
            removeTurn(id);
        }
    }

    /**
     * Interrupts work and rejects late requests for the same browser turn.
     *
     * @param id canceled turn
     */
    public synchronized void cancel(final UUID id) {
        if (closed) {
            return;
        }
        final Instant now = clock.instant();
        expire(now.minus(retention));
        // A cancellation can arrive before the inference request it targets.
        canceled.put(id, now);
        final Turn turn = removeTurn(id);
        if (turn != null) {
            interrupt(turn);
        }
    }

    /**
     * Returns capacity exactly once when a turn leaves the session.
     *
     * @param id turn to discard
     * @return removed turn, if present
     */
    private Turn removeTurn(final UUID id) {
        final Turn removed = turns.remove(id);
        if (removed != null) {
            workers.releaseTurn();
        }
        return removed;
    }

    /**
     * Wakes both kinds of waiter before interrupting the native task.
     *
     * @param turn cached turn whose workers should stop
     */
    private static void interrupt(final Turn turn) {
        turn.steps.values().forEach(work -> {
            work.result().completeExceptionally(canceledTurn());
            work.admitted().completeExceptionally(canceledTurn());
            work.task().cancel(true);
        });
    }

    /**
     * Reports cancellation consistently to queued and reconnecting callers.
     *
     * @return failure for a canceled turn
     */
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
    private synchronized Work attach(final UUID id, final Step step,
            final BiFunction<Turn, Runnable, ?> inference, final ExecutorService executor,
            final int concurrentContexts) {
        if (step.index() < 0) {
            throw new IllegalArgumentException("Chat turn step must be nonnegative");
        }
        final Instant now = clock.instant();
        expire(now.minus(retention));
        requireActiveSession(id);
        // Reserve capacity and publish the step before a release or cancellation can remove the turn.
        final Turn turn = turns.computeIfAbsent(id, key -> createTurn());
        turn.lastAccess = now;
        discardRetryableFailure(turn, step, concurrentContexts);
        return turn.steps.computeIfAbsent(step, key -> submit(turn, key, inference, executor));
    }

    /**
     * Rejects late requests after cancellation or session invalidation.
     *
     * @param id browser turn ID
     */
    private void requireActiveSession(final UUID id) {
        if (closed) {
            throw new ResponseStatusException(HttpStatus.GONE, "The chat session ended");
        }
        if (canceled.containsKey(id)) {
            throw canceledTurn();
        }
    }

    /**
     * Allocates a slot only for the first request of a turn.
     *
     * @return new empty turn
     */
    private Turn createTurn() {
        workers.reserveTurn();
        return new Turn();
    }

    /**
     * Makes a failed clip eligible for a new attempt at lower concurrency.
     *
     * @param turn current turn
     * @param step requested clip
     * @param requested new concurrency
     */
    private static void discardRetryableFailure(final Turn turn, final Step step, final int requested) {
        final Work cached = turn.steps.get(step);
        if (requested > 0 && cached != null && canRetrySpeech(cached.result(), requested)) {
            turn.steps.remove(step, cached);
        }
    }

    /**
     * Schedules a single native call with separate admission and completion signals.
     *
     * @param turn current turn
     * @param step key for a potential retry
     * @param inference native operation
     * @param executor pool for this operation
     * @return shared signals and the interruptible task
     */
    private Work submit(final Turn turn, final Step step, final BiFunction<Turn, Runnable, ?> inference,
            final ExecutorService executor) {
        final CompletableFuture<Object> result = new CompletableFuture<>();
        final CompletableFuture<Void> admitted = new CompletableFuture<>();
        final Future<?> task = executor.submit(Workspace.wrap(() -> {
            try {
                result.complete(inference.apply(turn, () -> admitted.complete(null)));
                admitted.complete(null);
            } catch (final Throwable error) {
                discardTransientFailure(turn, step, error);
                result.completeExceptionally(error);
                admitted.completeExceptionally(error);
            }
        }));
        return new Work(result, admitted, task);
    }

    /**
     * Evicts a transient failure before waking clients that may retry immediately.
     *
     * @param turn session turn that owns the failed work
     * @param step failed operation
     * @param error worker failure
     */
    private synchronized void discardTransientFailure(final Turn turn, final Step step, final Throwable error) {
        if (error instanceof EncoderContextLimitException || error instanceof SpeechCapacityException) {
            turn.steps.remove(step);
        }
    }

    /**
     * Allows a retry only after the requested context count drops below the failed peak.
     *
     * @param result cached result for a clip
     * @param requested concurrency on the new request
     * @return whether a user lowered concurrency after a recoverable speech allocation failure
     */
    private static boolean canRetrySpeech(final CompletableFuture<?> result, final int requested) {
        if (!result.isCompletedExceptionally()) {
            return false;
        }
        final Throwable failure = result.handle((value, error) -> error).join();
        return failure instanceof ModelMemoryException memory && requested < memory.getConcurrentSpeechContexts();
    }

    /**
     * Removes idle turns only after their work has finished.
     *
     * @param cutoff last access before which a turn is idle
     */
    synchronized void expire(final Instant cutoff) {
        turns.forEach((id, turn) -> {
            if (turn.lastAccess.isBefore(cutoff) && finished(turn)) {
                removeTurn(id);
            }
        });
        canceled.values().removeIf(time -> time.isBefore(cutoff));
    }

    /**
     * Checks whether the turn can be discarded without abandoning a worker.
     *
     * @param turn cached turn
     * @return true when every submitted step has a terminal result
     */
    private static boolean finished(final Turn turn) {
        return turn.steps.values().stream().allMatch(work -> work.result().isDone());
    }

    /** Cancels this session's work on timeout, invalidation or application shutdown. */
    @PreDestroy
    public synchronized void shutdown() {
        closed = true;
        // Mark the cache closed before interrupting workers that may still try to attach clips.
        turns.keySet().forEach(id -> interrupt(removeTurn(id)));
        canceled.clear();
        serial.shutdownNow();
        workers.unregister(this);
    }
}

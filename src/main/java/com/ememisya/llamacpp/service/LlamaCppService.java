package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.TtsParams;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.jni.NativeMemoryException;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.SpeechModels;
import com.ememisya.llamacpp.model.SummaryRequest;
import com.ememisya.llamacpp.model.TtsStreamRequest;
import com.ememisya.llamacpp.model.TtsClipRequest;
import com.ememisya.llamacpp.service.ModelMemoryException.Stage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Owns the loaded native weights and protects them until all active contexts finish. */
@Service
@ConditionalOnProperty(name = "llama.enabled", havingValue = "true")
@ConfigurationProperties(prefix = "llama")
public class LlamaCppService {

    /** Native bridge. */
    private final LlamaCpp llama = new LlamaCpp();

    /** Registry consulted on each load. */
    private final ModelCatalogService catalog;

    /** Default model for requests that omit a model ID. */
    private volatile Long selectedModelId;

    /** Current stage's model loads, protected by the inference monitor. */
    private final Map<ModelLoad, CompletableFuture<Long>> modelLoads = new LinkedHashMap<>();

    /** Loads up to three feature models concurrently without acquiring the inference monitor. */
    private final ExecutorService modelLoaders = Executors.newFixedThreadPool(3);

    /** Model pinned by the current group of Parler contexts. */
    private ModelLoad activeSpeechModel;

    /** Speech contexts holding a reference to the loaded model. */
    private int activeSpeechContexts;

    /** Concurrency limit established when the current group of speech contexts started. */
    private int speechContextLimit;

    /** Settings that affect GPU sizing for the active context group. */
    private SpeechMemoryPlan activeSpeechMemoryPlan;

    /** Deployment-wide maximum active speech contexts. Zero lets model settings set the limit. */
    private int maxSpeechContexts;

    /** Peak shared context count for the current group, held by failing requests until they report the error. */
    private AtomicInteger speechContextPeak;

    /** Model operations waiting for speech to drain before taking exclusive access. */
    private int exclusiveWaiters;

    /** Prevents queued work from touching the backend after shutdown. */
    private volatile boolean closed;

    /** Keeps token counting independent of the inference monitor. */
    private final Object tokenizerLock = new Object();

    /** Vocabulary and template for the most recently counted model file. */
    private Tokenizer tokenizer;

    /** Log level for ggml. */
    private String logLevel = "OFF";

    /**
     * Identifies the model and its current loading parameters.
     *
     * @param id registered model ID
     * @param path GGUF file path
     * @param gpuLayers offloaded layer count
     */
    private record ModelLoad(Long id, String path, int gpuLayers) {

        /** @param entry model registration and loading settings */
        private ModelLoad(final ModelEntry entry) {
            this(entry.getId(), entry.getPath(), entry.getGpuLayers());
        }
    }

    /** @param path GGUF file path
     * @param pointer vocabulary-only model handle */
    private record Tokenizer(String path, long pointer) {
    }

    /**
     * @param model registration for the pinned speech weights
     * @param pointer native model pointer
     * @param concurrent whether companion models are kept resident
     * @param contextPeak peak number of simultaneously pinned contexts in the same group
     */
    private record SpeechModel(ModelEntry model, long pointer, boolean concurrent, AtomicInteger contextPeak) {
    }

    /**
     * @param budgetMiB configured GPU memory target
     * @param contextSize configured context tokens
     * @param maxTokens configured generation limit
     * @param playSteps decoder steps per chunk
     * @param stride codec overlap in samples
     */
    private record SpeechMemoryPlan(int budgetMiB, int contextSize, int maxTokens, int playSteps, int stride) {
    }

    /** @param catalog registry of model entries */
    public LlamaCppService(final ModelCatalogService catalog) {
        this.catalog = catalog;
    }

    /** Initializes the backend. Models are loaded on demand. */
    @PostConstruct
    public void initializeBackend() {
        llama.setLogLevel(logLevel);
        llama.initBackend();
    }

    /** @return selected model ID, or null if the catalog is empty */
    public Long getSelectedModelId() {
        final Long selected = selectedModelId;
        return selected == null ? catalog.defaultModelId() : selected;
    }

    /**
     * Verifies that a model can be loaded and selects it for future requests.
     *
     * @param id model entry ID
     */
    public synchronized void selectModel(final Long id) {
        awaitSpeechIdle();
        ensureModel(resolveModel(id));
        selectedModelId = id;
    }

    /** @param id selected model in the restored working catalog */
    public synchronized void resetForRestore(final Long id) {
        awaitSpeechIdle();
        freeModelsOutside(Set.of());
        selectedModelId = id;
    }

    /**
     * Removes a model registration and releases its native resources if loaded.
     *
     * @param id model entry ID
     */
    public synchronized void deleteModel(final Long id) {
        awaitSpeechIdle();
        catalog.delete(id);
        if (id.equals(selectedModelId)) {
            selectedModelId = null;
        }
        final Set<ModelLoad> retained = new LinkedHashSet<>(modelLoads.keySet());
        retained.removeIf(model -> id.equals(model.id()));
        freeModelsOutside(retained);
    }

    /** @param requestedId requested model or null to use the default
     * @return entry for the requested model */
    private ModelEntry resolveModel(final Long requestedId) {
        final Long id = requestedId == null ? getSelectedModelId() : requestedId;
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Add a model entry first");
        }
        return catalog.requireModel(id);
    }

    /**
     * Loads one registered model for chat or a standalone inference request.
     *
     * @param entry model and loading settings
     * @return native model pointer
     */
    private long ensureModel(final ModelEntry entry) {
        return ensureModels(entry, Set.of(new ModelLoad(entry)));
    }

    /**
     * Replaces the previous stage's weights before loading the next group. Waits for every
     * load so successful companions stay available even if one model fails to load.
     *
     * @param entry model required by the current request
     * @param group models resident together during this stage, including the target
     * @return native pointer of the requested model
     */
    private long ensureModels(final ModelEntry entry, final Set<ModelLoad> group) {
        requireOpenBackend();
        freeModelsOutside(group);
        final ModelLoad target = new ModelLoad(entry);
        if (group.size() == 1) {
            final var previous = modelLoads.get(target);
            if (previous == null || previous.isCompletedExceptionally()) {
                final long pointer = withModelMemoryDiagnostics(entry, Stage.WEIGHTS, false,
                        () -> llama.loadModel(target.path(), target.gpuLayers()));
                modelLoads.put(target, CompletableFuture.completedFuture(pointer));
            }
        } else {
            for (final ModelLoad model : group) {
                modelLoads.computeIfAbsent(model, pending -> CompletableFuture.supplyAsync(
                        () -> llama.loadModel(pending.path(), pending.gpuLayers()), modelLoaders));
            }
            CompletableFuture.allOf(modelLoads.values().toArray(CompletableFuture<?>[]::new))
                    .handle((result, error) -> null).join();
        }
        try {
            return modelLoads.get(target).join();
        } catch (final CompletionException error) {
            if (error.getCause() instanceof NativeMemoryException cause) {
                throw new ModelMemoryException(entry.getId(), entry.getLabel(), Stage.WEIGHTS, group.size() > 1, cause);
            }
            if (error.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw error;
        }
    }

    /**
     * @param entry model that owns the operation
     * @param stage allocation phase
     * @param concurrent whether companion weights are kept resident
     * @param operation native operation
     * @param <T> result type
     * @return native result
     */
    private static <T> T withModelMemoryDiagnostics(final ModelEntry entry, final Stage stage,
            final boolean concurrent, final Supplier<T> operation) {
        try {
            return operation.get();
        } catch (final NativeMemoryException error) {
            throw new ModelMemoryException(entry.getId(), entry.getLabel(), stage, concurrent, error);
        }
    }

    /** @param entry registered model performing inference
     * @param target load settings for the requested model
     * @param companions optional registered speech models to preload
     * @return model configurations for this stage */
    private Set<ModelLoad> speechGroup(final ModelEntry entry, final ModelLoad target, final SpeechModels companions) {
        if (companions == null || entry.getPurpose() == ModelPurpose.CHAT) {
            return Set.of(target);
        }
        final Set<ModelLoad> group = new LinkedHashSet<>();
        group.add(target);
        addCompanion(group, entry, companions.bertModelId(), ModelPurpose.BERT_ENCODER);
        addCompanion(group, entry, companions.t5ModelId(), ModelPurpose.T5_ENCODER);
        addCompanion(group, entry, companions.ttsModelId(), ModelPurpose.TTS);
        return group;
    }

    /**
     * Adds a registered companion if it is still available for its assigned role.
     *
     * @param group models to load
     * @param target registered model performing inference
     * @param id optional companion ID
     * @param purpose companion role
     */
    private void addCompanion(final Set<ModelLoad> group, final ModelEntry target, final Long id,
            final ModelPurpose purpose) {
        if (id == null || purpose == target.getPurpose()) {
            return;
        }
        try {
            final ModelEntry companion = catalog.requireModel(id);
            if (companion.getPurpose() == purpose) {
                group.add(new ModelLoad(companion));
            }
        } catch (final ResponseStatusException error) {
            if (error.getStatusCode() != HttpStatus.NOT_FOUND) {
                throw error;
            }
        }
    }

    /**
     * Uses the requested chat model or selects a chat model when an auxiliary model is selected.
     *
     * @param requestedId requested model ID, if supplied
     * @return model registered for chat
     */
    private ModelEntry resolveChatModel(final Long requestedId) {
        if (requestedId != null) {
            final ModelEntry requested = catalog.requireModel(requestedId);
            if (requested.getPurpose() == ModelPurpose.CHAT) {
                return requested;
            }
        }
        final List<ModelEntry> chatModels = catalog.list().stream()
                .filter(entry -> entry.getPurpose() == ModelPurpose.CHAT).toList();
        return chatModels.stream().filter(entry -> entry.getId().equals(selectedModelId)).findFirst()
                .or(() -> chatModels.stream().findFirst())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Add a chat model first"));
    }

    /**
     * Generates a chat response and publishes preview text.
     * @param request generation settings and conversation
     * @param onPiece receives generated token bytes
     * @return generated response
     */
    public synchronized String generate(final ChatRequest request, final Consumer<byte[]> onPiece) {
        awaitSpeechIdle();
        final ModelEntry entry = resolveChatModel(request.getModelEntryId());
        final long pointer = ensureModel(entry);
        return withModelMemoryDiagnostics(entry, Stage.CONTEXT, false, () ->
                llama.generateChatWithPreview(pointer, request.getChatParams(), request.getMessages(), onPiece));
    }

    /**
     * Generates a chat summary.
     *
     * @param request summary prompt and generation settings
     * @return generated summary
     */
    public synchronized String summarize(final SummaryRequest request) {
        awaitSpeechIdle();
        final ModelEntry entry = catalog.requireModel(request.modelEntryId());
        if (entry.getPurpose() != ModelPurpose.SUMMARY) {
            throw new IllegalArgumentException("The selected model is not registered for summaries");
        }
        final ModelEntry chat = catalog.requireModel(request.chatModelId());
        if (chat.getPurpose() != ModelPurpose.CHAT) {
            throw new IllegalArgumentException("The model to restore is not registered for chat");
        }

        final String summary;
        try {
            // A single-model stage evicts the chat and speech weights before loading.
            final long pointer = ensureModel(entry);
            summary = withModelMemoryDiagnostics(entry, Stage.CONTEXT, false,
                    () -> llama.generateChat(pointer, request.chatParams(), request.messages(), null));
        } catch (final RuntimeException | Error failure) {
            try {
                freeModelsOutside(Set.of());
                ensureModel(chat);
            } catch (final RuntimeException | Error restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            throw failure;
        }
        ensureModel(chat);
        return summary;
    }

    /**
     * Counts the tokens in the request's prompt on the requested model.
     *
     * @param request selected model and conversation
     * @return prompt token count
     */
    public int getTokenCount(final ChatRequest request) {
        final Long id = request.getModelEntryId() == null ? getSelectedModelId() : request.getModelEntryId();
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Add a model entry first");
        }
        final String path = catalog.requireModel(id).getPath();
        synchronized (tokenizerLock) {
            requireOpenBackend();
            if (tokenizer == null || !path.equals(tokenizer.path())) {
                final Tokenizer next = new Tokenizer(path, llama.loadTokenizer(path));
                freeTokenizer();
                tokenizer = next;
            }
            return llama.countChatTokens(tokenizer.pointer(), request.getMessages());
        }
    }

    /**
     * Runs the requested encoder with a temporary context.
     *
     * @param request encoder settings and prompt
     * @return JSON encoder result
     */
    public synchronized String encode(final ChatRequest request) {
        awaitSpeechIdle();
        final ModelEntry entry = resolveModel(request.getModelEntryId());
        final ModelLoad target = new ModelLoad(entry);
        final Set<ModelLoad> group = speechGroup(entry, target, request.getSpeechModels());
        final long pointer = ensureModels(entry, group);
        return withModelMemoryDiagnostics(entry, Stage.CONTEXT, group.size() > 1,
                () -> llama.encodeChat(pointer, request.getChatParams(), request.getMessages(),
                        request.isTruncateEncoderInput()));
    }

    /**
     * Runs GoEmotion over supplied embeddings.
     *
     * @param embeddings token-by-dimension matrix
     * @return classification scores as JSON
     */
    public String classifyEmbeddings(final float[][] embeddings) {
        return llama.classifyEmbeddings(embeddings);
    }

    /**
     * Generates Parler audio with a fresh context and optional conditioning.
     *
     * @param request speech text, generation settings, and optional embeddings
     * @return base64-encoded audio
     */
    public String generateTts(final TtsClipRequest request) {
        return generateTts(request, () -> { });
    }

    /**
     * @param request speech text, generation settings, and optional embeddings
     * @param admitted signals that this request acquired a speech context
     * @return base64-encoded audio
     */
    public String generateTts(final TtsClipRequest request, final Runnable admitted) {
        final TtsParams params = request.getTtsParams();
        final int requested = params.concurrentContexts();
        final SpeechModel speech = acquireSpeechModel(request.getModelEntryId(), request.getSpeechModels(),
                request.getChatParams(), params, 0, -1, false);
        return renderSpeech(speech, requested, () -> {
            admitted.run();
            return llama.generateSpeech(speech.pointer(), request.getChatParams(), request.getMessages(),
                    request.getEmbeddings(), params.repeatPenalty());
        });
    }

    /**
     * @param request complete ordered speech plan for one reply
     * @param turnId browser turn ID
     * @param turns manages the clip workers and retains completed audio for retries
     * @return base64-encoded WAV
     */
    public String generateTtsStream(final TtsStreamRequest request, final UUID turnId, final ChatTurnService turns) {
        final TtsParams params = request.ttsParams();
        if (request.modelEntryId() == null || request.chatParams() == null
                || request.clips() == null || request.clips().isEmpty()) {
            throw new IllegalArgumentException("A Parler model, generation settings and speech clips are required");
        }
        final List<float[][]> embeddings = request.embeddings() == null ? List.of() : request.embeddings();
        for (final var clip : request.clips()) {
            if (clip == null || clip.text() == null || clip.text().isBlank()) {
                throw new IllegalArgumentException("Each speech clip needs text");
            }
            final Integer voice = clip.embeddingIndex();
            if (voice != null && (voice < 0 || voice >= embeddings.size() || embeddings.get(voice) == null)) {
                throw new IllegalArgumentException("Speech clip references an unavailable T5 embedding");
            }
        }
        final int contexts = params.concurrentContexts();
        final int playSteps = params.playSteps() == null ? 10 : params.playSteps();
        final int stride = params.stride() == null ? -1 : params.stride();
        return SpeechWav.assemble(turns.runSpeechStreamClips(turnId, request.clips().size(), contexts, index -> {
            final var clip = request.clips().get(index);
            final var voice = clip.embeddingIndex() == null ? null : embeddings.get(clip.embeddingIndex());
            final SpeechModel speech = acquireSpeechModel(request.modelEntryId(), request.speechModels(),
                    request.chatParams(), params, playSteps, stride, true);
            return renderSpeech(speech, contexts, () -> llama.generateParlerClip(speech.pointer(), request.chatParams(),
                    List.of(new ChatMessage(ChatMessageRole.USER, clip.text())), voice, playSteps, stride,
                    params.repeatPenalty()));
        }));
    }

    /**
     * @param speech pinned model for this clip
     * @param requested concurrency requested for speech
     * @param render native generation operation
     * @return encoded clip
     */
    private String renderSpeech(final SpeechModel speech, final int requested, final Supplier<String> render) {
        try {
            return render.get();
        } catch (final NativeMemoryException error) {
            final int contexts = Math.min(requested, speech.contextPeak().get());
            throw new ModelMemoryException(speech.model().getId(), speech.model().getLabel(), Stage.CONTEXT,
                    speech.concurrent(), contexts > 1 ? contexts : 0, error);
        } finally {
            releaseSpeechModel();
        }
    }

    /** Releases the current request's reference to the loaded speech model. */
    private synchronized void releaseSpeechModel() {
        activeSpeechContexts--;
        if (activeSpeechContexts == 0) {
            activeSpeechModel = null;
            speechContextPeak = null;
            activeSpeechMemoryPlan = null;
        }
        notifyAll();
    }

    /** @param modelEntryId selected Parler model
     * @param companions models to keep resident with Parler
     * @param params context and sampler settings
     * @param tts speech generation and memory settings
     * @param playSteps decoder steps between codec chunks
     * @param stride codec overlap in samples
     * @param waitForContext whether to wait for a free context
     * @return model pinned until this speech context finishes */
    private synchronized SpeechModel acquireSpeechModel(final Long modelEntryId, final SpeechModels companions,
            final ChatParams params, final TtsParams tts, final int playSteps, final int stride,
            final boolean waitForContext) {
        while (true) {
            requireOpenBackend();
            final ModelEntry entry = resolveModel(modelEntryId);
            final ModelLoad target = new ModelLoad(entry);
            final Set<ModelLoad> group = speechGroup(entry, target, companions);
            final int requested = entry.getPurpose() == ModelPurpose.TTS ? tts.concurrentContexts() : 1;
            final int limit = maxSpeechContexts == 0 ? requested : Math.min(maxSpeechContexts, requested);
            final Integer budget = tts.gpuMemoryBudgetMiB();
            final SpeechMemoryPlan memoryPlan = budget == null ? null
                    : new SpeechMemoryPlan(budget, params.getContextSize(), params.getMaxTokens(), playSteps, stride);
            if (exclusiveWaiters == 0 && activeSpeechContexts == 0) {
                final long pointer = ensureModels(entry, group);
                speechContextLimit = budget != null && target.gpuLayers() != 0 && limit > 1
                        ? llama.estimateParlerConcurrency(pointer, params, budget, limit, playSteps, stride)
                        : limit;
                speechContextPeak = new AtomicInteger(1);
                activeSpeechModel = target;
                activeSpeechMemoryPlan = memoryPlan;
                activeSpeechContexts++;
                return new SpeechModel(entry, pointer, group.size() > 1, speechContextPeak);
            }
            if (exclusiveWaiters == 0 && target.equals(activeSpeechModel) && modelLoads.keySet().equals(group)
                    && Objects.equals(activeSpeechMemoryPlan, memoryPlan)
                    && activeSpeechContexts < Math.min(limit, speechContextLimit)) {
                activeSpeechContexts++;
                speechContextPeak.accumulateAndGet(activeSpeechContexts, Math::max);
                return new SpeechModel(entry, modelLoads.get(target).join(), group.size() > 1, speechContextPeak);
            }
            if (!waitForContext) {
                throw new SpeechCapacityException();
            }
            awaitModelChange();
        }
    }

    /** Waits for exclusive access while holding this service's monitor. */
    private void awaitSpeechIdle() {
        exclusiveWaiters++;
        try {
            while (activeSpeechContexts > 0) {
                awaitModelChange();
            }
        } finally {
            exclusiveWaiters--;
            notifyAll();
        }
    }

    /** Releases the service monitor while waiting for speech capacity or a model switch. */
    private void awaitModelChange() {
        try {
            wait();
        } catch (final InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Waiting for model was interrupted", error);
        }
    }

    /** Rejects new native calls once shutdown starts. */
    private void requireOpenBackend() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Inference was canceled");
        }
        if (closed) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Inference backend is shutting down");
        }
    }

    /** @param maxSpeechContexts server-wide ceiling, or zero to let the model settings limit concurrency */
    public void setMaxSpeechContexts(final int maxSpeechContexts) {
        if (maxSpeechContexts < 0) {
            throw new IllegalArgumentException("The server speech context limit must be nonnegative");
        }
        this.maxSpeechContexts = maxSpeechContexts;
    }

    /** @return server-wide maximum active speech contexts, or zero for no deployment cap */
    public int getMaxSpeechContexts() {
        return maxSpeechContexts;
    }

    /** @param logLevel ggml log level */
    public void setLogLevel(final String logLevel) {
        this.logLevel = logLevel;
    }

    /** @return ggml log level */
    public String getLogLevel() {
        return logLevel;
    }

    /** @param retained models to keep while replacing the current stage or shutting down */
    private void freeModelsOutside(final Set<ModelLoad> retained) {
        final var iterator = modelLoads.entrySet().iterator();
        while (iterator.hasNext()) {
            final var load = iterator.next();
            if (!retained.contains(load.getKey())) {
                if (!load.getValue().isCompletedExceptionally()) {
                    llama.freeModel(load.getValue().join());
                }
                iterator.remove();
            }
        }
    }

    /** Releases the cached vocabulary while holding the tokenizer lock. */
    private void freeTokenizer() {
        if (tokenizer != null) {
            llama.freeModel(tokenizer.pointer());
            tokenizer = null;
        }
    }

    /** Releases native resources during application shutdown. */
    @PreDestroy
    public synchronized void shutdown() {
        closed = true;
        awaitSpeechIdle();
        freeModelsOutside(Set.of());
        modelLoaders.shutdown();
        synchronized (tokenizerLock) {
            freeTokenizer();
            llama.freeBackend();
        }
    }
}

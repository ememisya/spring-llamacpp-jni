package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.model.GeneratedImage;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.TtsParams;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.jni.NativeBridge;
import com.ememisya.llamacpp.jni.NativeMemoryException;
import com.ememisya.llamacpp.jni.SpeechOptions;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ImageProgress;
import com.ememisya.llamacpp.model.ImageRequest;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import com.ememisya.llamacpp.model.SpeechModels;
import com.ememisya.llamacpp.model.SummaryRequest;
import com.ememisya.llamacpp.model.TtsClipRequest;
import com.ememisya.llamacpp.model.TtsStreamRequest;
import com.ememisya.llamacpp.service.ModelCatalogService.PromptModel;
import com.ememisya.llamacpp.service.ModelMemoryException.Stage;
import com.ememisya.llamacpp.service.SpeechEngine.MemoryPlan;
import com.ememisya.llamacpp.session.Workspace;
import com.ememisya.llamacpp.worker.WorkerClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Owns the loaded native weights and protects them until all active contexts finish. */
@Service
@Scope(value = "workspace", proxyMode = ScopedProxyMode.TARGET_CLASS)
@ConditionalOnProperty(name = "llama.enabled", havingValue = "true")
@ConfigurationProperties(prefix = "llama")
public class LlamaCppService implements Workspace.Resource {

    /** Native bridge. */
    private final NativeBridge llama;

    /** Child process owning every cached handle. */
    private final WorkerClient worker;

    /** Registry consulted on each load. */
    private final ModelCatalogService catalog;

    /** Default model for requests that omit a model ID. */
    private volatile Long selectedModelId;

    /** Current stage's model loads, protected by the inference monitor. */
    private final Map<ModelLoad, CompletableFuture<Long>> modelLoads = new LinkedHashMap<>();

    /** Loads up to three feature models concurrently without acquiring the inference monitor. */
    private final ExecutorService modelLoaders = Executors.newFixedThreadPool(3);

    /** Model pinned by the current group of speech contexts. */
    private ModelLoad activeSpeechModel;

    /** Speech contexts holding a reference to the loaded model. */
    private int activeSpeechContexts;

    /** Concurrency limit established when the current group of speech contexts started. */
    private int speechContextLimit;

    /** Settings that affect GPU sizing for the active context group. */
    private MemoryPlan activeSpeechMemoryPlan;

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
     * @param purpose determines the native loader and handle ownership
     */
    private record ModelLoad(Long id, String path, int gpuLayers, ModelPurpose purpose) {

        /**
         * Captures the loading settings used to identify resident weights.
         *
         * @param entry model registration and loading settings
         */
        private ModelLoad(final ModelEntry entry) {
            this(entry.getId(), entry.getPath(), entry.getGpuLayers(), entry.getPurpose());
        }
    }

    /** @param path GGUF file path
     * @param pointer vocabulary-only model handle */
    private record Tokenizer(String path, long pointer) {
    }

    /**
     * @param model registration for the pinned speech weights
     * @param pointer native model pointer
     * @param projector pinned native projector handle or zero
     * @param concurrent whether companion models are kept resident
     * @param contextPeak peak number of simultaneously pinned contexts in the same group
     */
    private record SpeechModel(ModelEntry model, long pointer, long projector, boolean concurrent, AtomicInteger contextPeak) {
    }

    /**
     * Captures the model and capacity requirements of a speech request.
     *
     * @param entry requested registration
     * @param target loading parameters
     * @param group weights needed for this request
     * @param limit context limit before GPU sizing
     * @param projector required speech module, if applicable
     * @param memory optional sizing inputs
     */
    private record SpeechPlan(ModelEntry entry, ModelLoad target, Set<ModelLoad> group, int limit,
            ModelEntry projector, MemoryPlan memory) {
    }

    /**
     * Connects native inference to the working catalog.
     *
     * @param catalog registry of model entries
     */
    LlamaCppService(final ModelCatalogService catalog) {
        worker = null;
        llama = new LlamaCpp();
        this.catalog = catalog;
    }

    /**
     * Run all native inference in the session's child process.
     * @param catalog workspace model catalog
     * @param memory resident memory observer
     */
    @Autowired
    public LlamaCppService(final ModelCatalogService catalog, final MemoryUsageService memory) {
        worker = new WorkerClient(memory.listener());
        llama = worker.bridge();
        this.catalog = catalog;
    }

    @Override
    public boolean retired() {
        return worker != null && worker.isClosed();
    }

    /** Initializes the backend. Models are loaded on demand. */
    @PostConstruct
    public void initializeBackend() {
        llama.setLogLevel(logLevel);
        llama.initBackend();
    }

    /**
     * Chooses the catalog default until a model has been selected.
     *
     * @return selected model ID, or null if the catalog is empty
     */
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

    /**
     * Drops stale weights before using the restored model selection.
     *
     * @param id selected model in the restored working catalog
     */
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

    /**
     * Resolves the effective registration for a request.
     *
     * @param requestedId requested model or null to use the default
     * @return entry for the requested model
     */
    private ModelEntry resolveModel(final Long requestedId) {
        final Long id = requestedId == null ? getSelectedModelId() : requestedId;
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Add a model entry first");
        }
        final ModelEntry entry = catalog.requireModel(id);
        if (entry.getPurpose().isAudioProjector()) {
            throw new IllegalArgumentException("Select an audio projector in Feature Slots under Text-to-Speech");
        }
        if (entry.getPurpose().isImage()) {
            throw new IllegalArgumentException("Use Image mode for FLUX model registrations");
        }
        return entry;
    }

    /**
     * Loads one registered model for chat or a standalone inference request.
     *
     * @param entry model and loading settings
     * @return native model pointer
     */
    private long ensureModel(final ModelEntry entry) {
        final Set<ModelLoad> group = new LinkedHashSet<>();
        group.add(new ModelLoad(entry));
        final ModelEntry projector = addProjector(group, entry);
        final long pointer = ensureModels(entry, group);
        if (projector != null) {
            loadedPointer(projector, new ModelLoad(projector), false);
        }
        return pointer;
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
            loadSingleModel(entry, target);
        } else {
            loadCompanions(group);
        }
        return loadedPointer(entry, target, group.size() > (entry.getPurpose().usesAudioProjector() ? 2 : 1));
    }

    /**
     * Retries a failed companion load when the model is requested on its own.
     *
     * @param entry registered model
     * @param target loading parameters
     */
    private void loadSingleModel(final ModelEntry entry, final ModelLoad target) {
        final var previous = modelLoads.get(target);
        if (previous == null || previous.isCompletedExceptionally()) {
            final long pointer = withModelMemoryDiagnostics(entry, Stage.WEIGHTS, false,
                    () -> loadWeights(target));
            modelLoads.put(target, CompletableFuture.completedFuture(pointer));
        }
    }

    /**
     * @param model registered weight file and role
     * @return handle owned by the stage until it is evicted
     */
    private long loadWeights(final ModelLoad model) {
        final long handle = openWeights(model);
        if (handle == 0) {
            throw new NativeMemoryException("Could not allocate model weights");
        }
        return handle;
    }

    /**
     * Load a native model or audio projector into this worker.
     * @param model model and device configuration
     * @return native handle
     */
    private long openWeights(final ModelLoad model) {
        if (model.purpose().isAudioProjector()) {
            return llama.loadProjector(model.path(), SpeechEngine.representation(model.purpose()), model.gpuLayers() != 0);
        }
        return model.purpose() == ModelPurpose.FLUX_PUP
                ? llama.loadPromptUpsampler(model.path(), model.gpuLayers())
                : llama.loadModel(model.path(), model.gpuLayers());
    }

    /**
     * Waits for all concurrent loads so successful weights remain available after a failure.
     *
     * @param group models required for the speech stage
     */
    private void loadCompanions(final Set<ModelLoad> group) {
        for (final ModelLoad model : group) {
            modelLoads.computeIfAbsent(model, pending -> CompletableFuture.supplyAsync(
                    () -> loadWeights(pending), modelLoaders));
        }
        // Each model reports its own failure when it becomes the requested target.
        CompletableFuture.allOf(modelLoads.values().toArray(CompletableFuture<?>[]::new))
                .handle((result, error) -> null).join();
    }

    /**
     * Resolves the requested load with diagnostics for that model.
     *
     * @param entry registered model
     * @param target loading parameters
     * @param concurrent whether companion weights were loaded
     * @return native model handle
     */
    private long loadedPointer(final ModelEntry entry, final ModelLoad target, final boolean concurrent) {
        try {
            return modelLoads.get(target).join();
        } catch (final CompletionException error) {
            // Report a failed preload once and let the next request retry the same file.
            modelLoads.remove(target);
            if (error.getCause() instanceof NativeMemoryException cause) {
                throw new ModelMemoryException(entry.getId(), entry.getLabel(), Stage.WEIGHTS, concurrent, cause);
            }
            if (error.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw error;
        }
    }

    /**
     * Attaches the model identity and allocation phase to native memory failures.
     *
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

    /**
     * Builds the set of weights that must remain resident during this speech stage.
     *
     * @param entry registered model performing inference
     * @param target load settings for the requested model
     * @param companions optional registered speech models to preload
     * @return model configurations for this stage
     */
    private Set<ModelLoad> speechGroup(final ModelEntry entry, final ModelLoad target, final SpeechModels companions) {
        final Set<ModelLoad> group = new LinkedHashSet<>();
        group.add(target);
        if (companions == null || entry.getPurpose() == ModelPurpose.CHAT) {
            return group;
        }
        addCompanion(group, entry, companions.bertModelId(), ModelPurpose.BERT_ENCODER);
        final ModelEntry decoder = addCompanion(group, entry, companions.ttsModelId(), ModelPurpose.TTS);
        if (decoder != null) {
            addProjector(group, decoder);
        }
        if (!entry.getPurpose().usesAudioProjector() && (decoder == null || !decoder.getPurpose().usesAudioProjector())) {
            addCompanion(group, entry, companions.t5ModelId(), ModelPurpose.T5_ENCODER);
        }
        return group;
    }

    /**
     * @param group weights to load together
     * @param entry main model for this stage
     * @return the required projector, or null for a standalone model
     */
    private ModelEntry addProjector(final Set<ModelLoad> group, final ModelEntry entry) {
        if (!entry.getPurpose().usesAudioProjector()) {
            return null;
        }
        final ModelEntry projector = catalog.requireSpeechProjector(SpeechEngine.forModel(entry).projector);
        group.add(new ModelLoad(projector));
        return projector;
    }

    /**
     * Adds a registered companion if it is still available for its assigned role.
     *
     * @param group models to load
     * @param target registered model performing inference
     * @param id optional companion ID
     * @param purpose companion role
     * @return the matching registration or null
     */
    private ModelEntry addCompanion(final Set<ModelLoad> group, final ModelEntry target, final Long id,
            final ModelPurpose purpose) {
        if (id == null || purpose == target.getPurpose().slotPurpose()) {
            return null;
        }
        try {
            final ModelEntry companion = catalog.requireModel(id);
            if (companion.getPurpose().slotPurpose() == purpose) {
                group.add(new ModelLoad(companion));
                return companion;
            }
        } catch (final ResponseStatusException error) {
            if (error.getStatusCode() != HttpStatus.NOT_FOUND) {
                throw error;
            }
        }
        return null;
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
     * Runs the image stages exclusively. Keep the selected chat model ID
     * so the next text turn can reload it on demand.
     *
     * @param request standalone prompts and optional PNG or JPEG inputs
     * @param progress receives stage changes and completed diffusion steps
     * @return base64 PNG for the assistant message
     */
    public synchronized GeneratedImage generateImage(final ImageRequest request, final Consumer<ImageProgress> progress) {
        progress.accept(new ImageProgress(ImageProgress.Stage.PREPARING));
        final var stages = catalog.requireImageModels();
        final var flux = stages.model().getFluxParams();
        final byte[] encoder = imagePath(stages.encoder());
        final byte[] model = imagePath(stages.model());
        final byte[] vae = imagePath(stages.vae());
        final int version = stages.model().getPurpose().fluxVersion();
        if (request.negativePrompt() != null && (!stages.model().getPurpose().isKleinBase() || flux.guidanceScale() == 1)) {
            throw new IllegalArgumentException("Negative prompts require Klein Base with guidance other than 1");
        }
        final int referenceCount = request.imageToImage() ? 0 : request.references().size();
        final String prompt = ImageReferences.resolve(request.prompt(), version, referenceCount);
        final String negative = request.negativePrompt() == null ? null
                : ImageReferences.resolve(request.negativePrompt(), version, referenceCount);
        final int[][] images = ImageReferences.prepare(request, stages.model().getPurpose(), flux);
        final byte[] adapter = stages.lora() == null ? null : imagePath(stages.lora());
        final byte[] clip = stages.clip() == null ? null : imagePath(stages.clip());
        final byte[] tokenizer = version == 1 && stages.encoder().getPath().toLowerCase(java.util.Locale.ROOT)
                .endsWith(".safetensors") ? t5Tokenizer() : null;
        if (stages.upsampler() != null) {
            imagePath(stages.upsampler().model());
        }
        awaitSpeechIdle();
        requireOpenBackend();
        freeModelsOutside(Set.of());
        final String expanded = imageCaption(request.prompt(), stages.upsampler(), progress);
        final String caption = expanded.equals(request.prompt()) ? prompt : ImageReferences.resolve(expanded, version, referenceCount);
        progress.accept(new ImageProgress(ImageProgress.Stage.ENCODING));
        final int[] clipTokens = clip == null ? null : ClipTokenizer.encode(caption);
        final int[] pixels = withModelMemoryDiagnostics(stages.model(), Stage.CONTEXT, false,
                () -> llama.generateImage(encoder, model, vae, caption.getBytes(StandardCharsets.UTF_8),
                flux.width(), flux.height(), flux.steps(), flux.shift(), stages.tokenLimit(),
                stages.encoder().getGpuLayers(), stages.model().getGpuLayers(),
                flux.seed() == null ? ThreadLocalRandom.current().nextInt() : flux.seed(),
                version, flux.guidanceScale(), adapter, adapter == null ? 1 : stages.lora().getAdapterWeight(),
                clip, clipTokens, images, tokenizer, flux.capacity(), request.imageToImage(), flux.strength(),
                negative == null ? null : negative.getBytes(StandardCharsets.UTF_8),
                step -> progress.accept(new ImageProgress(step == flux.steps()
                        ? ImageProgress.Stage.DECODING : ImageProgress.Stage.DENOISING, step, flux.steps()))));
        if (pixels == null || pixels.length != flux.width() * flux.height()) {
            throw new IllegalStateException("FLUX returned an incomplete image");
        }
        final BufferedImage image = new BufferedImage(flux.width(), flux.height(), BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, flux.width(), flux.height(), pixels, 0, flux.width());
        try (var png = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", png)) {
                throw new IllegalStateException("PNG encoding is unavailable");
            }
            return new GeneratedImage(Base64.getEncoder().encodeToString(png.toByteArray()), expanded);
        } catch (final IOException error) {
            throw new IllegalStateException("Could not encode the generated image", error);
        }
    }

    /**
     * All image turns resolve their positive prompt here before any text encoder runs.
     * @param prompt typed prompt or the output of Draw Scene
     * @param upsampler optional prompt expansion model
     * @param progress receives the expansion stage only when it runs
     * @return caption shared by the transformer's text encoders
     */
    private String imageCaption(final String prompt, final PromptModel upsampler,
            final Consumer<ImageProgress> progress) {
        if (upsampler == null) {
            return prompt;
        }
        progress.accept(new ImageProgress(ImageProgress.Stage.EXPANDING_PROMPT));
        final var mentions = ImageReferences.mentions(prompt);
        String system = upsampler.profile().getSystemMessage();
        if (!mentions.isEmpty()) {
            system = (system == null || system.isBlank() ? "" : system + "\n\n")
                    + "Keep each @imageN reference exactly as written, in order and attached to the same subject or edit.";
        }
        final ChatMessage user = new ChatMessage(ChatMessageRole.USER, prompt);
        final String expanded = generateCaption(upsampler, system == null || system.isBlank() ? List.of(user)
                : List.of(new ChatMessage(ChatMessageRole.SYSTEM, system), user));
        // A text-only upsampler cannot recover which pixels a dropped or reassigned ID described.
        return mentions.equals(ImageReferences.mentions(expanded)) ? expanded : prompt;
    }

    /** @return standard T5 vocabulary omitted from the standalone safetensors weights */
    private static byte[] t5Tokenizer() {
        try (var input = new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                LlamaCppService.class.getResourceAsStream("/t5/tokenizer.json.gz")))) {
            return input.readAllBytes();
        } catch (final IOException error) {
            throw new IllegalStateException("Could not load the T5 tokenizer", error);
        }
    }

    /**
     * Describes the conversation without changing the selected chat registration.
     * @param request text history and summaries
     * @return prompt for the regular image pipeline
     */
    public synchronized String generateScenePrompt(final ScenePromptRequest request) {
        final PromptModel scene = catalog.requireScenePromptModel();
        imagePath(scene.model());
        final var messages = ScenePromptBuilder.messages(scene.model().getScenePromptParams(), request);
        awaitSpeechIdle();
        return generateCaption(scene, messages);
    }

    /**
     * Runs a short-lived text model with a fully assembled prompt.
     * @param promptModel scene model or prompt upsampler with its sampler settings
     * @param messages model-specific chat messages
     * @return caption with reasoning removed
     */
    private String generateCaption(final PromptModel promptModel, final List<ChatMessage> messages) {
        final ModelEntry entry = promptModel.model();
        try {
            final long pointer = ensureModel(entry);
            final String response = withModelMemoryDiagnostics(entry, Stage.CONTEXT, false,
                    () -> llama.generateChat(pointer, promptModel.profile(), messages, null));
            final int end = response.lastIndexOf("</think>");
            final String caption = response.substring(end < 0 ? 0 : end + "</think>".length()).strip();
            if (caption.isBlank() || caption.startsWith("<think>")) {
                throw new IllegalStateException(entry.getLabel() + " produced no image caption");
            }
            return caption;
        } finally {
            freeModelsOutside(Set.of());
        }
    }

    /**
     * Validates each file before unloading the current chat model.
     * @param entry image stage from the working catalog
     * @return path encoded for the native bridge
     */
    private static byte[] imagePath(final ModelEntry entry) {
        final Path path = Path.of(entry.getPath());
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IllegalStateException("Cannot read the model file for " + entry.getLabel());
        }
        return entry.getPath().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Generates a chat summary.
     *
     * @param request summary prompt and generation settings
     * @return generated summary
     */
    public synchronized String summarize(final SummaryRequest request) {
        awaitSpeechIdle();
        final ModelEntry entry = requirePurpose(request.modelEntryId(), ModelPurpose.SUMMARY,
                "The selected model is not registered for summaries");
        final ModelEntry chat = requirePurpose(request.chatModelId(), ModelPurpose.CHAT,
                "The model to restore is not registered for chat");
        final String summary;
        try {
            // Evict the chat weights before loading the summary model.
            final long pointer = ensureModel(entry);
            summary = withModelMemoryDiagnostics(entry, Stage.CONTEXT, false,
                    () -> llama.generateChat(pointer, request.chatParams(), request.messages(), null));
        } catch (final RuntimeException | Error failure) {
            recoverChatModel(chat, failure);
            throw failure;
        }
        ensureModel(chat);
        return summary;
    }

    /**
     * Checks a model's role before changing the resident weights.
     *
     * @param id registration ID
     * @param purpose expected role
     * @param message error detail for a mismatched role
     * @return matching registration
     */
    private ModelEntry requirePurpose(final Long id, final ModelPurpose purpose, final String message) {
        final ModelEntry entry = catalog.requireModel(id);
        if (entry.getPurpose() != purpose) {
            throw new IllegalArgumentException(message);
        }
        return entry;
    }

    /**
     * Restores the original chat model while preserving the primary summary failure.
     *
     * @param chat registration selected before summarization
     * @param failure error to report to the caller
     */
    private void recoverChatModel(final ModelEntry chat, final Throwable failure) {
        try {
            freeModelsOutside(Set.of());
            ensureModel(chat);
        } catch (final RuntimeException | Error restoreFailure) {
            failure.addSuppressed(restoreFailure);
        }
    }

    /**
     * Counts the tokens in the request's prompt on the requested model.
     *
     * @param request selected model and conversation
     * @return prompt token count
     */
    public int getTokenCount(final ChatRequest request) {
        final String path = resolveModel(request.getModelEntryId()).getPath();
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
     * Generates speech with a fresh context and optional conditioning.
     *
     * @param request speech text, generation settings, and optional embeddings
     * @return base64-encoded audio
     */
    public String generateTts(final TtsClipRequest request) {
        return generateTts(request, () -> { });
    }

    /**
     * Signals admission after pinning the model and before starting synthesis.
     *
     * @param request speech text, generation settings, and optional embeddings
     * @param admitted signals that this request acquired a speech context
     * @return base64-encoded audio
     */
    public String generateTts(final TtsClipRequest request, final Runnable admitted) {
        final TtsParams params = request.getTtsParams();
        final int requested = params.concurrentContexts();
        final SpeechModel speech = acquireSpeechModel(request.getModelEntryId(), request.getSpeechModels(),
                request.getChatParams(), params, false);
        return renderSpeech(speech, requested, () -> {
            admitted.run();
            // Keep the legacy standalone chat call independent of the speech engine registry.
            if (speech.model().getPurpose() == ModelPurpose.CHAT) {
                return llama.generateChat(speech.pointer(), request.getChatParams(), request.getMessages(),
                        request.getEmbeddings());
            }
            final SpeechEngine engine = SpeechEngine.forModel(speech.model());
            final SpeechOptions options = engine.options(speech.projector(),
                    engine.sample(catalog, speech.model()), params, false);
            return engine.render(llama, speech.pointer(), request.getChatParams(), request.getMessages(),
                    request.getEmbeddings(), options);
        });
    }

    /**
     * Renders the validated clip plan and assembles one WAV in playback order.
     *
     * @param request complete ordered speech plan for one reply
     * @param turnId browser turn ID
     * @param turns manages the clip workers and retains completed audio for retries
     * @return base64-encoded WAV
     */
    public String generateTtsStream(final TtsStreamRequest request, final UUID turnId, final ChatTurnService turns) {
        validateStream(request);
        final ModelEntry model = resolveModel(request.modelEntryId());
        final SpeechEngine engine = SpeechEngine.forModel(model);
        final byte[] sample = engine.sample(catalog, model);
        final List<String> clips = turns.runSpeechStreamClips(turnId, request.clips().size(),
                request.ttsParams().concurrentContexts(), index -> renderStreamClip(request, engine, sample, index));
        return SpeechWav.assemble(clips, engine.sampleRate);
    }

    /**
     * Checks all clip references before allocating a single speech context.
     *
     * @param request speech plan for the reply
     */
    private static void validateStream(final TtsStreamRequest request) {
        if (request.modelEntryId() == null || request.chatParams() == null
                || request.clips() == null || request.clips().isEmpty()) {
            throw new IllegalArgumentException("A speech model, generation settings and speech clips are required");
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
    }

    /**
     * Synthesizes one validated clip with its optional T5 conditioning.
     *
     * @param request complete speech plan
     * @param engine backend selected at the start of this reply
     * @param sample recording shared by every clip
     * @param index clip position in the plan
     * @return encoded PCM for this clip
     */
    private String renderStreamClip(final TtsStreamRequest request, final SpeechEngine engine,
            final byte[] sample, final int index) {
        final TtsParams params = request.ttsParams();
        final var clip = request.clips().get(index);
        final var voice = clip.embeddingIndex() == null ? null : request.embeddings().get(clip.embeddingIndex());
        final SpeechModel speech = acquireSpeechModel(request.modelEntryId(), request.speechModels(),
                request.chatParams(), params, true);
        return renderSpeech(speech, params.concurrentContexts(), () -> {
            if (SpeechEngine.forModel(speech.model()) != engine) {
                throw new IllegalStateException("Speech engine changed during synthesis");
            }
            return engine.render(llama, speech.pointer(), request.chatParams(),
                    List.of(new ChatMessage(ChatMessageRole.USER, clip.text())), voice,
                    engine.options(speech.projector(), sample, params, true));
        });
    }

    /**
     * Releases the speech context even if synthesis fails.
     *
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

    /**
     * Admits a compatible context while preserving priority for exclusive model changes.
     *
     * @param modelEntryId selected speech model
     * @param companions models to keep resident during speech synthesis
     * @param params context and sampler settings
     * @param tts speech generation and memory settings
     * @param stream server-managed stream workers wait for a free context
     * @return model pinned until this speech context finishes
     */
    private synchronized SpeechModel acquireSpeechModel(final Long modelEntryId, final SpeechModels companions,
            final ChatParams params, final TtsParams tts, final boolean stream) {
        while (true) {
            requireOpenBackend();
            // A waiting request must recheck the catalog after each model change.
            final SpeechPlan plan = speechPlan(modelEntryId, companions, params, tts, stream);
            if (exclusiveWaiters == 0 && (activeSpeechContexts == 0 || canShareSpeech(plan))) {
                return pinSpeechModel(plan, params);
            }
            if (!stream) {
                throw new SpeechCapacityException();
            }
            awaitModelChange();
        }
    }

    /**
     * Resolves the weights and context limits for one admission attempt.
     *
     * @param modelEntryId requested model ID
     * @param companions additional speech models
     * @param params generation profile
     * @param tts concurrency and memory budget
     * @param stream whether the server assembles the clips
     * @return requirements for the current catalog
     */
    private SpeechPlan speechPlan(final Long modelEntryId, final SpeechModels companions, final ChatParams params,
            final TtsParams tts, final boolean stream) {
        final ModelEntry entry = resolveModel(modelEntryId);
        final ModelLoad target = new ModelLoad(entry);
        final Set<ModelLoad> group = speechGroup(entry, target, companions);
        final SpeechEngine engine = entry.getPurpose().slotPurpose() == ModelPurpose.TTS ? SpeechEngine.forModel(entry) : null;
        final ModelEntry projector = addProjector(group, entry);
        final int requested = engine == null ? 1 : tts.concurrentContexts();
        final int limit = maxSpeechContexts == 0 ? requested : Math.min(maxSpeechContexts, requested);
        final MemoryPlan memory = engine == null ? null : engine.memoryPlan(tts, params, stream);
        return new SpeechPlan(entry, target, group, limit, projector, memory);
    }

    /**
     * Allows concurrent clips only when their weights and GPU sizing are compatible.
     *
     * @param plan requested speech configuration
     * @return whether another context can share the active model
     */
    private boolean canShareSpeech(final SpeechPlan plan) {
        return plan.target().equals(activeSpeechModel) && modelLoads.keySet().equals(plan.group())
                && Objects.equals(activeSpeechMemoryPlan, plan.memory())
                && activeSpeechContexts < Math.min(plan.limit(), speechContextLimit);
    }

    /**
     * Pins one context under the inference monitor until rendering releases it.
     *
     * @param plan admitted speech configuration
     * @param params generation profile used for GPU sizing
     * @return model reference with the shared peak context count
     */
    private SpeechModel pinSpeechModel(final SpeechPlan plan, final ChatParams params) {
        final boolean concurrent = plan.group().size() > (plan.projector() == null ? 1 : 2);
        final long pointer = activeSpeechContexts == 0 ? ensureModels(plan.entry(), plan.group())
                : loadedPointer(plan.entry(), plan.target(), concurrent);
        final long projector = plan.projector() == null ? 0
                : loadedPointer(plan.projector(), new ModelLoad(plan.projector()), concurrent);
        if (activeSpeechContexts == 0) {
            final MemoryPlan memory = plan.memory();
            speechContextLimit = memory != null && plan.target().gpuLayers() != 0 && plan.limit() > 1
                    ? memory.capacity(llama, pointer, params, plan.limit())
                    : plan.limit();
            speechContextPeak = new AtomicInteger();
            activeSpeechModel = plan.target();
            activeSpeechMemoryPlan = memory;
        }
        activeSpeechContexts++;
        speechContextPeak.accumulateAndGet(activeSpeechContexts, Math::max);
        return new SpeechModel(plan.entry(), pointer, projector, concurrent, speechContextPeak);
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

    /**
     * Configures the deployment ceiling for concurrent speech synthesis.
     *
     * @param maxSpeechContexts server-wide ceiling, or zero to let the model settings limit concurrency
     */
    public void setMaxSpeechContexts(final int maxSpeechContexts) {
        if (maxSpeechContexts < 0) {
            throw new IllegalArgumentException("The server speech context limit must be nonnegative");
        }
        this.maxSpeechContexts = maxSpeechContexts;
    }

    /**
     * Exposes the limit advertised to speech clients.
     *
     * @return server-wide maximum active speech contexts, or zero for no deployment cap
     */
    public int getMaxSpeechContexts() {
        return maxSpeechContexts;
    }

    /**
     * Sets the native log level used during backend initialization.
     *
     * @param logLevel ggml log level
     */
    public void setLogLevel(final String logLevel) {
        this.logLevel = logLevel;
    }

    /**
     * Reads the configured native logging level.
     *
     * @return ggml log level
     */
    public String getLogLevel() {
        return logLevel;
    }

    /**
     * Unloads weights that are no longer needed by the current inference stage.
     *
     * @param retained models to keep while replacing the current stage or shutting down
     */
    private void freeModelsOutside(final Set<ModelLoad> retained) {
        final var iterator = modelLoads.entrySet().iterator();
        while (iterator.hasNext()) {
            final var load = iterator.next();
            if (!retained.contains(load.getKey())) {
                if (!load.getValue().isCompletedExceptionally()) {
                    final long pointer = load.getValue().join();
                    if (load.getKey().purpose().isAudioProjector()) {
                        llama.freeProjector(pointer);
                    } else {
                        llama.freeModel(pointer);
                    }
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
    public void shutdown() {
        if (worker != null) {
            closed = true;
            worker.close();
            modelLoaders.shutdownNow();
            return;
        }
        shutdownLocal();
    }

    /** Release standalone JNI handles after all in-process calls have finished. */
    private synchronized void shutdownLocal() {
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

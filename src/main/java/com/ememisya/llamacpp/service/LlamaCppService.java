package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelEntry.Purpose;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.model.ChatRequest;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Owns the single loaded native model and serializes access to its context. */
@Service
@ConditionalOnProperty(name = "llama.enabled", havingValue = "true")
@ConfigurationProperties(prefix = "llama")
public class LlamaCppService {

    /** Native bridge. */
    private final LlamaCpp llama = new LlamaCpp();

    /** Registry consulted on each load. */
    private final ModelCatalogService catalog;

    /** Default model for requests that omit a model ID. */
    private Long selectedModelId;

    /** Model configuration currently in native memory. */
    private LoadedModel loadedModel;

    /** Pointer to the loaded model. */
    private long modelPtr;

    /** Pointer to the reusable context. */
    private long contextPtr;

    /** Settings of the current context. */
    private ContextSettings contextSettings;

    /** Log level for ggml. */
    private String logLevel = "OFF";

    /**
     * Identifies the model and its current loading parameters.
     *
     * @param id registered model ID
     * @param path GGUF file path
     * @param gpuLayers offloaded layer count
     */
    private record LoadedModel(Long id, String path, int gpuLayers) {
    }

    /**
     * Identifies requests that can reuse the same context.
     *
     * @param contextSize context size
     * @param batchSize logical batch size
     * @param uBatchSize physical batch size
     * @param systemMessages system prompts in order
     * @param samplingSettings sampler values that trigger a context reset
     */
    private record ContextSettings(int contextSize, int batchSize, int uBatchSize,
            List<String> systemMessages, List<Number> samplingSettings) {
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
    public synchronized Long getSelectedModelId() {
        return selectedModelId == null ? catalog.defaultModelId() : selectedModelId;
    }

    /**
     * Verifies that a model can be loaded and selects it for future requests.
     *
     * @param id model entry ID
     */
    public synchronized void selectModel(final Long id) {
        ensureModel(id);
        selectedModelId = id;
    }

    /** @param id selected model in the restored working catalog */
    public synchronized void resetForRestore(final Long id) {
        freeModel();
        selectedModelId = id;
    }

    /**
     * Removes a model registration and releases its native resources if loaded.
     *
     * @param id model entry ID
     */
    public synchronized void deleteModel(final Long id) {
        catalog.delete(id);
        if (id.equals(selectedModelId)) {
            selectedModelId = null;
        }
        if (loadedModel != null && id.equals(loadedModel.id())) {
            freeModel();
        }
    }

    /**
     * Loads the requested model and releases any previous model and context.
     *
     * @param requestedId model entry ID, or null for the default selection
     */
    private void ensureModel(final Long requestedId) {
        final Long id = requestedId == null ? getSelectedModelId() : requestedId;
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Add a model entry first");
        }
        ensureModel(catalog.requireModel(id));
    }

    /**
     * Loads a registered model and releases the previous model and context when necessary.
     *
     * @param entry model and loading settings
     */
    private void ensureModel(final ModelEntry entry) {
        final LoadedModel target = new LoadedModel(entry.getId(), entry.getPath(), entry.getGpuLayers());
        if (!target.equals(loadedModel)) {
            freeModel();
            modelPtr = llama.loadModel(target.path(), target.gpuLayers());
            loadedModel = target;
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
            if (requested.getPurpose() == Purpose.CHAT) {
                return requested;
            }
        }
        final List<ModelEntry> chatModels = catalog.list().stream()
                .filter(entry -> entry.getPurpose() == Purpose.CHAT).toList();
        return chatModels.stream().filter(entry -> entry.getId().equals(selectedModelId)).findFirst()
                .or(() -> chatModels.stream().findFirst())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Add a chat model first"));
    }

    /**
     * Generates a response on the requested chat model.
     *
     * @param request generation settings and conversation
     * @param forceNewContext whether to discard the current context
     * @return generated response
     */
    public synchronized String generate(final ChatRequest request, final boolean forceNewContext) {
        ensureModel(resolveChatModel(request.getModelEntryId()));
        prepareContext(request, forceNewContext);
        try {
            return llama.generateChatWithContext(modelPtr, contextPtr, request.getChatParams(),
                    request.getMessages(), false, false, null);
        } catch (final RuntimeException error) {
            freeContext();
            throw error;
        }
    }

    /**
     * Counts the tokens in the request's prompt on the requested model.
     *
     * @param request generation settings and conversation
     * @return prompt token count
     */
    public synchronized int getTokenCount(final ChatRequest request) {
        ensureModel(request.getModelEntryId());
        prepareContext(request, false);
        return llama.countChatTokens(modelPtr, contextPtr, request.getMessages());
    }

    /**
     * Recreates the active context when its model, settings, or system prompts change.
     *
     * @param request generation settings and conversation
     * @param forceNewContext whether to discard the current context
     */
    private void prepareContext(final ChatRequest request, final boolean forceNewContext) {
        final ChatParams params = request.getChatParams();
        final List<String> systemMessages = request.getMessages().stream()
                .filter(message -> message != null && message.getRole() == ChatMessageRole.SYSTEM)
                .map(ChatMessage::getContent).toList();
        final List<Number> samplingSettings = List.of(params.getRngSeed(), params.getDryAllowedLength(),
                params.getDryPenaltyLastN(), params.getPenaltyLastN(), params.getDryBase(),
                params.getDryMultiplier(), params.getDynamicTemperature(), params.getFreqPenalty(),
                params.getMinP(), params.getPresencePenalty(), params.getRepeatPenalty(),
                params.getTemperature());
        final ContextSettings settings = new ContextSettings(params.getContextSize(),
                params.getBatchSize(), params.getuBatchSize(), systemMessages, samplingSettings);
        if (forceNewContext || !settings.equals(contextSettings)) {
            freeContext();
            contextPtr = llama.createContext(modelPtr, settings.contextSize(),
                    settings.batchSize(), settings.uBatchSize());
            contextSettings = settings;
        }
    }

    /**
     * Runs the requested encoder with a temporary context.
     *
     * @param request encoder settings and prompt
     * @param applyTemplate whether to apply the chat template
     * @param withEmbeddings whether to return embeddings with decoded text
     * @param decode whether to run the decoder
     * @return JSON encoder result
     */
    public synchronized String encode(final ChatRequest request, final boolean applyTemplate,
            final boolean withEmbeddings, final boolean decode) {
        ensureModel(request.getModelEntryId());
        freeContext();
        return llama.encodeChat(modelPtr, request.getChatParams(), request.getMessages(),
                applyTemplate, withEmbeddings, decode);
    }

    /**
     * Runs a named classifier over supplied embeddings.
     *
     * @param type classifier identifier
     * @param embeddings token-by-dimension matrix
     * @return classification scores as JSON
     */
    public String classifyEmbeddings(final String type, final float[][] embeddings) {
        return llama.classifyEmbeddings(type, embeddings);
    }

    /**
     * Generates Parler audio with a fresh context and optional conditioning.
     *
     * @param request speech text, generation settings, and optional embeddings
     * @return base64-encoded audio
     */
    public synchronized String generateTts(final ChatRequest request) {
        ensureModel(request.getModelEntryId());
        freeContext();
        final ChatParams params = request.getChatParams();
        return llama.generateChat(modelPtr, params, request.getMessages(),
                false, false, request.getEmbeddings());
    }

    /** @param logLevel ggml log level */
    public void setLogLevel(final String logLevel) {
        this.logLevel = logLevel;
    }

    /** @return ggml log level */
    public String getLogLevel() {
        return logLevel;
    }

    /** Releases the loaded model and its context. */
    private void freeModel() {
        freeContext();
        if (modelPtr != 0) {
            llama.freeModel(modelPtr);
            modelPtr = 0;
        }
        loadedModel = null;
    }

    /** Frees the context before switching models or changing context settings. */
    private void freeContext() {
        if (contextPtr != 0) {
            llama.freeContext(contextPtr);
            contextPtr = 0;
        }
        contextSettings = null;
    }

    /** Releases native resources during application shutdown. */
    @PreDestroy
    public synchronized void shutdown() {
        freeModel();
        llama.freeBackend();
    }
}

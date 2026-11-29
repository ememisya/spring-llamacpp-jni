package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.jni.LlamaCpp;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Service responsible for managing the lifecycle of the llama.cpp backend,
 * including backend initialization, model loading, context creation, inference,
 * and cleanup. This class wraps the JNI bridge and exposes a safe,
 * Spring-managed interface for interacting with llama.cpp.
 *
 * <p>
 * Lifecycle:
 * <ul>
 * <li>{@link #initializeBackendAndModel()} is invoked automatically at
 * startup</li>
 * <li>{@link #shutdown()} is invoked automatically during application
 * shutdown</li>
 * </ul>
 */
@Service
@ConditionalOnProperty(name = "llama.enabled", havingValue = "true")
@ConfigurationProperties(prefix = "llama")
public class LlamaCppService {

    /**
     * JNI bridge instance for interacting with llama.cpp.
     */
    private LlamaCpp llama = new LlamaCpp();

    /**
     * Last model slot loaded into memory
     */
    private int loadedSlot = 0;

    /**
     * Pointer to the loaded llama.cpp model.
     */
    private long modelPtr;

    /**
     * Pointer to the active llama.cpp context.
     */
    private long contextPtr;

    /**
     * Log level for ggml.
     */    
    private String logLevel = "OFF";

    /**
     * Filesystem path to the GGUF model file.
     */
    private List<String> modelPath = new ArrayList<>();

    /**
     * Labels to the GGUF model file.
     */
    private List<String> modelLabel = new ArrayList<>();

    /**
     * Number of GPU layers to offload (999 = default auto).
     */
    private List<Integer> gpuLayers = new ArrayList<>();

    /**
     * Configured model indexes for the application's specialized features.
     */
    private FeatureSlots featureSlots = new FeatureSlots();

    /** Text template used to condition Parler TTS on the detected emotion. */
    private String ttsDescription = "Thomas speaks moderately slowly in a ${emotion} tone with emphasis and high quality audio.";

    /** Optional sampling overrides for Parler TTS requests. */
    private TtsSettings ttsSettings = new TtsSettings();

    /**
     * Default constructor.
     */
    public LlamaCppService() {
    }

    /**
     * Initializes the llama.cpp backend and loads the model. This method is
     * invoked automatically by Spring after bean construction.
     */
    @PostConstruct
    public void initializeBackendAndModel() {
        llama.setLogLevel(getLogLevel());
        if (modelPath.isEmpty()) {
            throw new IllegalStateException(
                    "You must specify at least one "
                    + "llama.model-path in configuration");
        }
        if (modelPath.size() != gpuLayers.size()) {
            throw new IllegalStateException(
                    "llama.model-path in configuration must match "
                    + "llama.gpu-layers size");
        }
        llama.initBackend();
        loadModel(0, 0);
    }

    /**
     * Frees the currently loaded llama.cpp model, if one exists.
     *
     * <p>
     * Safe to call multiple times. After the model is released the internal
     * model pointer is reset to zero.
     * </p>
     */
    public void freeModel() {
        if (modelPtr != 0) {
            llama.freeModel(modelPtr);
            modelPtr = 0;
        }
    }

    /**
     * Loads the configured GGUF model if it has not already been loaded.
     *
     * <p>
     * The model path is read from the configured Spring property and loaded
     * through the JNI bridge. If a model is already loaded, this method does
     * nothing.
     * </p>
     *
     * @param modelIndex which model to load
     * @param gpuLayersIndex how many layers to offload to GPU
     */
    public void loadModel(final int modelIndex, final int gpuLayersIndex) {
        if (modelIndex < 0 || modelIndex >= modelPath.size()) {
            throw new IllegalArgumentException("modelIndex is out of bounds");
        }
        if (gpuLayersIndex < 0 || gpuLayersIndex >= gpuLayers.size()) {
            throw new IllegalArgumentException(
                    "gpuLayersIndex is out of bounds");
        }
        if (modelPtr == 0) {
            modelPtr = llama.loadModel(
                    modelPath.get(modelIndex), gpuLayers.get(gpuLayersIndex));
            loadedSlot = modelIndex;
        }
    }

    /**
     * Creates a new llama.cpp context if one does not already exist.
     *
     * @param contextSize number of tokens the context can hold (n_ctx)
     * @param batchSize batch size for token processing (n_batch)
     * @param uBatchSize micro-batch size (n_ubatch)
     */
    public void initializeContext(
            final int contextSize,
            final int batchSize,
            final int uBatchSize
    ) {
        if (contextPtr == 0) {
            contextPtr = llama.createContext(modelPtr, contextSize,
                    batchSize, uBatchSize);
        }
    }

    /**
     * Generates a chat response using the active llama.cpp context.
     *
     * @param params chat parameters including messages and sampler
     * configuration
     * @param isEncoder whether to run encoder inference only
     * @param embeddings embeddings
     * @return generated text from llama.cpp
     * @throws IllegalStateException if the context has not been initialized
     */
    public String generate(final ChatParams params,
            final boolean isEncoder,
            final float[][] embeddings) {
        if (contextPtr == 0) {
            throw new IllegalStateException(
                    "Context not initialized, please try again...");
        }
        return llama.generateWithContext(modelPtr, contextPtr, params,
                isEncoder, false, embeddings);
    }

    /**
     * Generates a chat response using the active llama.cpp context.
     *
     * @param params chat parameters including messages and sampler
     * configuration
     * @param isEncoder whether to run encoder inference only
     * @return generated text from llama.cpp
     * @throws IllegalStateException if the context has not been initialized
     */
    public String generate(final ChatParams params,
            final boolean isEncoder) {
        return generate(params, isEncoder, null);
    }

    /**
     * Runs an encoder request with explicit prompt-template and embedding
     * output options.
     *
     * @param params request containing messages and context settings
     * @param applyTemplate whether to apply the model's chat template
     * @param withEmbeddings whether to include encoder embeddings with decoded text
     * @param decode whether to run the decoder after encoding
     * @return JSON encoder response
     */
    public String encode(final ChatParams params,
            final boolean applyTemplate,
            final boolean withEmbeddings,
            final boolean decode) {
        if (modelPtr == 0) {
            throw new IllegalStateException("Model is not loaded");
        }
        freeContext();
        return llama.encode(modelPtr, params, applyTemplate, withEmbeddings, decode);
    }

    /**
     * Runs a named classifier over supplied encoder embeddings.
     *
     * @param type classifier identifier
     * @param embeddings token-by-dimension matrix returned by an encoder
     * @return classifier result JSON or a validation error
     */
    public String classifyEmbeddings(final String type, final float[][] embeddings) {
        return llama.classifyEmbeddings(type, embeddings);
    }

    /**
     * Generates Parler audio with a fresh context so external T5 embeddings
     * are available while llama.cpp reserves the Parler graph.
     *
     * @param params chat and sampling parameters
     * @param embeddings optional token-by-dimension T5 encoder output
     * @return base64-encoded generated audio
     */
    public String generateTts(final ChatParams params, final float[][] embeddings) {
        if (modelPtr == 0) {
            throw new IllegalStateException("Model is not loaded");
        }
        return llama.generate(modelPtr, params, false, false, embeddings);
    }


    /**
     * Generates a chat response using the active llama.cpp context.
     *
     * @param params chat parameters including messages and sampler
     * configuration
     * @return generated text from llama.cpp
     * @throws IllegalStateException if the context has not been initialized
     */
    public String generate(final ChatParams params) {
        return generate(params, false, null);
    }

    /**
     * Calculates the number of tokens given a chat body
     *
     * @param params chat parameters including messages and sampler
     * configuration
     * @return generated text from llama.cpp
     * @throws IllegalStateException if the context has not been initialized
     */
    public Integer getTokenCount(final ChatParams params) {
        if (contextPtr == 0) {
            throw new IllegalStateException(
                    "Context not initialized, please try again...");
        }

        return llama.getTokenCount(modelPtr, contextPtr, params);
    }

    /**
     * Checks whether or not context is initialized
     *
     * @return true if context is initialized
     */
    public boolean isContextInitialized() {
        return contextPtr != 0;
    }

    /**
     * Sets the list of filesystem paths to the GGUF model files.
     *
     * @param modelPath list of model file paths
     */
    public void setModelPath(final List<String> modelPath) {
        this.modelPath = modelPath;
    }

    /**
     * Gets the list of model file paths.
     *
     * @return list of model file paths
     */
    public List<String> getModelPath() {
        return modelPath;
    }
    
    /**
     * Sets the log level for ggml
     *
     * @param logLevel log level
     */
    public void setLogLevel(final String logLevel) {
        this.logLevel = logLevel;
    }

    /**
     * Gets the log level set for ggml
     *
     * @return log level
     */
    public String getLogLevel() {
        return logLevel;
    }

    /**
     * Sets the list of labels to the GGUF model files.
     *
     * @param modelLabel list of model labels
     */
    public void setModelLabel(final List<String> modelLabel) {
        this.modelLabel = modelLabel;
    }

    /**
     * Gets the list of model labels.
     *
     * @return list of model labels
     */
    public List<String> getModelLabel() {
        return modelLabel;
    }

    /**
     * Sets the number of GPU layers to offload.
     *
     * @param gpuLayers number of layers
     */
    public void setGpuLayers(final List<Integer> gpuLayers) {
        this.gpuLayers = gpuLayers;
    }

    /**
     * Gets the number of GPU layers to offload.
     *
     * @return number of GPU layers
     */
    public List<Integer> getGpuLayers() {
        return gpuLayers;
    }

    /**
     * Sets the model slots used by specialized features.
     *
     * @param featureSlots feature model indexes
     */
    public void setFeatureSlots(final FeatureSlots featureSlots) {
        this.featureSlots = featureSlots;
    }

    /**
     * Gets the model slots used by specialized features.
     *
     * @return feature model indexes
     */
    public FeatureSlots getFeatureSlots() {
        return featureSlots;
    }

    /**
     * Sets the Parler TTS description template.
     *
     * @param ttsDescription description template containing an emotion token
     */
    public void setTtsDescription(final String ttsDescription) {
        this.ttsDescription = ttsDescription;
    }

    /**
     * Gets the Parler TTS description template.
     *
     * @return description template containing an emotion token
     */
    public String getTtsDescription() {
        return ttsDescription;
    }

    /**
     * Gets optional Parler sampling overrides.
     *
     * @return Parler sampling settings
     */
    public TtsSettings getTtsSettings() {
        return ttsSettings;
    }

    /**
     * Sets optional Parler sampling overrides.
     *
     * @param ttsSettings Parler sampling settings
     */
    public void setTtsSettings(final TtsSettings ttsSettings) {
        this.ttsSettings = ttsSettings == null ? new TtsSettings() : ttsSettings;
    }

    /**
     * Spring-bound model indexes for specialized application features.
     */
    public static class FeatureSlots {

        /** Model index configured for the BERT encoder. */
        private Integer bertEncoderSlot;

        /** Model index configured for the T5 encoder. */
        private Integer t5EncoderSlot;

        /** Model index configured for text-to-speech generation. */
        private Integer ttsModelSlot;

        /**
         * Gets the configured BERT encoder model index.
         *
         * @return BERT encoder model index
         */
        public Integer getBertEncoderSlot() {
            return bertEncoderSlot;
        }

        /**
         * Sets the BERT encoder model index.
         *
         * @param bertEncoderSlot BERT encoder model index
         */
        public void setBertEncoderSlot(final Integer bertEncoderSlot) {
            this.bertEncoderSlot = bertEncoderSlot;
        }

        /**
         * Gets the configured T5 encoder model index.
         *
         * @return T5 encoder model index
         */
        public Integer getT5EncoderSlot() {
            return t5EncoderSlot;
        }

        /**
         * Sets the T5 encoder model index.
         *
         * @param t5EncoderSlot T5 encoder model index
         */
        public void setT5EncoderSlot(final Integer t5EncoderSlot) {
            this.t5EncoderSlot = t5EncoderSlot;
        }

        /**
         * Gets the configured text-to-speech model index.
         *
         * @return text-to-speech model index
         */
        public Integer getTtsModelSlot() {
            return ttsModelSlot;
        }

        /**
         * Sets the text-to-speech model index.
         *
         * @param ttsModelSlot text-to-speech model index
         */
        public void setTtsModelSlot(final Integer ttsModelSlot) {
            this.ttsModelSlot = ttsModelSlot;
        }
    }

    /**
     * Spring-bound context and sampler overrides used by Parler TTS.
     */
    public static class TtsSettings {

        /** Context length override; {@code null} keeps the chat setting. */
        private Integer contextLength;

        /** Logical batch size override; {@code null} keeps the chat setting. */
        private Integer batchSize;

        /** Micro-batch size override; {@code null} keeps the chat setting. */
        private Integer uBatchSize;

        /** Temperature override; {@code null} leaves the chat setting in place. */
        private Float temperature;

        /** Top-k override; {@code null} leaves the chat setting in place. */
        private Integer topK;

        /** Parler random seed override. */
        private Integer rngSeed;

        /** Parler min-p threshold override. */
        private Float minP;

        /** Parler decoder step limit override. */
        private Integer maxTokens;

        /**
         * Gets the Parler context-length override.
         *
         * @return configured context length, or {@code null}
         */
        public Integer getContextLength() {
            return contextLength;
        }

        /**
         * Sets the Parler context-length override.
         *
         * @param contextLength configured context length, or {@code null}
         */
        public void setContextLength(final Integer contextLength) {
            this.contextLength = contextLength;
        }

        /**
         * Gets the Parler batch size override.
         *
         * @return configured batch size, or {@code null}
         */
        public Integer getBatchSize() {
            return batchSize;
        }

        /**
         * Sets the Parler batch size override.
         *
         * @param batchSize configured batch size, or {@code null}
         */
        public void setBatchSize(final Integer batchSize) {
            this.batchSize = batchSize;
        }

        /**
         * Gets the Parler micro-batch size override.
         *
         * @return configured micro-batch size, or {@code null}
         */
        public Integer getuBatchSize() {
            return uBatchSize;
        }

        /**
         * Sets the Parler micro-batch size override.
         *
         * @param uBatchSize configured micro-batch size, or {@code null}
         */
        public void setuBatchSize(final Integer uBatchSize) {
            this.uBatchSize = uBatchSize;
        }

        /**
         * Gets the Parler temperature override.
         *
         * @return configured temperature, or {@code null}
         */
        public Float getTemperature() {
            return temperature;
        }

        /**
         * Sets the Parler temperature override.
         *
         * @param temperature configured temperature, or {@code null}
         */
        public void setTemperature(final Float temperature) {
            this.temperature = temperature;
        }

        /**
         * Gets the Parler top-k override.
         *
         * @return configured top-k value, or {@code null}
         */
        public Integer getTopK() {
            return topK;
        }

        /**
         * Sets the Parler top-k override.
         *
         * @param topK configured top-k value, or {@code null}
         */
        public void setTopK(final Integer topK) {
            this.topK = topK;
        }

        /**
         * Gets the Parler decoder step limit override.
         *
         * @return configured value, or {@code null}
         */
        public Integer getMaxTokens() {
            return maxTokens;
        }

        /**
         * Sets the Parler decoder step limit override.
         *
         * @param maxTokens configured value, or {@code null}
         */
        public void setMaxTokens(final Integer maxTokens) {
            this.maxTokens = maxTokens;
        }

        /**
         * Gets the Parler min-p threshold override.
         *
         * @return configured value, or {@code null}
         */
        public Float getMinP() {
            return minP;
        }

        /**
         * Sets the Parler min-p threshold override.
         *
         * @param minP configured value, or {@code null}
         */
        public void setMinP(final Float minP) {
            this.minP = minP;
        }

        /**
         * Gets the Parler random seed override.
         *
         * @return configured value, or {@code null}
         */
        public Integer getRngSeed() {
            return rngSeed;
        }

        /**
         * Sets the Parler random seed override.
         *
         * @param rngSeed configured value, or {@code null}
         */
        public void setRngSeed(final Integer rngSeed) {
            this.rngSeed = rngSeed;
        }
    }

    /**
     * Gets the last loaded model slot
     *
     * @return loadedSlot
     */
    public int getLoadedSlot() {
        return loadedSlot;
    }

    /**
     * Frees the active llama.cpp context if one exists. Safe to call multiple
     * times.
     */
    public void freeContext() {
        if (contextPtr != 0) {
            llama.freeContext(contextPtr);
            contextPtr = 0;
        }
    }

    /**
     * Shuts down the llama.cpp backend, freeing both the context and model.
     * This method is invoked automatically by Spring during application
     * shutdown.
     */
    @PreDestroy
    public void shutdown() {
        freeContext();
        freeModel();
        llama.freeBackend();
    }
}

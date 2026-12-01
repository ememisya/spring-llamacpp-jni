package com.ememisya.llamacpp.jni;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * JNI bridge for interacting with the native llama.cpp library.
 *
 * <p>
 * This class exposes low-level native methods for:
 * <ul>
 * <li>Backend initialization and shutdown</li>
 * <li>Model loading and unloading</li>
 * <li>Context creation and destruction</li>
 * <li>Stateless and stateful text generation</li>
 * </ul>
 *
 * <p>
 * All heavy lifting is performed in native code. This class contains no
 * business logic and is intentionally lightweight and stateless.</p>
 *
 * <p>Native methods throw {@link IllegalArgumentException} for invalid or
 * unsupported inputs and {@link IllegalStateException} for native operation
 * failures. They do not encode failures in returned strings.</p>
 */
public class LlamaCpp {

    /**
     * Sets the process DLL search directory on Microsoft Windows.
     *
     * <p>
     * This method is implemented in native code and is used to ensure that
     * dependent native libraries can be resolved from the extracted library
     * directory. On non-Windows platforms this method is not required.
     * </p>
     *
     * @param path absolute path containing native library dependencies
     */
    public static native void setDllDirectory(final String path);

    /**
     * Initializes the llama.cpp backend (e.g., GPU initialization, threading).
     * Must be called before loading a model.
     */
    public native void initBackend();
    
    /**
     * Initializes the ggml log level.  Must be called before everything.
     * @param logLevel Log level for ggml
     */
    public native void setLogLevel(final String logLevel);

    /**
     * Frees backend resources allocated by llama.cpp. Should be called once
     * during application shutdown.
     */
    public native void freeBackend();

    /**
     * Loads a GGUF model file into memory.
     *
     * @param modelPath filesystem path to the GGUF model
     * @param gpuLayers number of layers to offload to GPU (0 = CPU only)
     * @return pointer to the loaded model
     * @throws IllegalArgumentException if the model path is missing or empty
     * @throws IllegalStateException if the model cannot be loaded
     */
    public long loadModel(final String modelPath, final int gpuLayers) {
        return loadModelFile(modelPath == null ? null : modelPath.getBytes(StandardCharsets.UTF_8), gpuLayers);
    }

    /**
     * Passes a filesystem path as standard UTF-8, which llama.cpp expects.
     *
     * @param modelPath UTF-8 path bytes
     * @param gpuLayers number of layers to offload
     * @return loaded model pointer
     */
    private native long loadModelFile(final byte[] modelPath, final int gpuLayers);

    /**
     * Frees a previously loaded model.
     *
     * @param modelPtr pointer returned by {@link #loadModel(String, int)}
     */
    public native void freeModel(final long modelPtr);

    /**
     * Performs stateless text generation. A temporary context is created
     * internally for this call.
     *
     * @param modelPtr pointer to the loaded model
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param isEncoder whether to run encoder inference only
     * @param thinking search templates in model and disable thinking if false
     * @param embeddings embeddings
     * @return generated text
     * @throws IllegalArgumentException if inputs are invalid or unsupported
     * @throws IllegalStateException if native generation fails
     */
    public native String generateChat(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages,
            final boolean isEncoder, final boolean thinking,
            final float[][] embeddings);

    /**
     * Performs stateful text generation using an existing llama_context.
     *
     * @param modelPtr pointer to the loaded model
     * @param ctxPtr pointer to an existing llama_context
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param isEncoder whether to run encoder inference only
     * @param thinking search templates in model and disable thinking if false
     * @param embeddings embeddings
     * @return generated text
     * @throws IllegalArgumentException if inputs are invalid or unsupported
     * @throws IllegalStateException if native generation fails
     */
    public native String generateChatWithContext(
            final long modelPtr,
            final long ctxPtr,
            final ChatParams params,
            final List<ChatMessage> messages,
            final boolean isEncoder,
            final boolean thinking,
            final float[][] embeddings
    );

    /**
     * Returns the number of tokens in a given chat body.
     *
     * @param modelPtr pointer to the loaded model
     * @param ctxPtr pointer to an existing llama_context
     * @param messages prompt messages
     * @return number of tokens after tokenization
     * @throws IllegalArgumentException if the prompt is invalid
     * @throws IllegalStateException if token counting fails
     */
    public native int countChatTokens(
            final long modelPtr,
            final long ctxPtr,
            final List<ChatMessage> messages
    );

    /**
     * Creates a new llama.cpp context for stateful generation.
     *
     * @param modelPtr pointer to the loaded model
     * @param contextSize context size (n_ctx)
     * @param batchSize batch size (n_batch)
     * @param uBatchSize micro-batch size (n_ubatch)
     * @return pointer to the created context
     * @throws IllegalArgumentException if the model or batch sizes are invalid
     * @throws IllegalStateException if llama.cpp cannot initialize the context
     */
    public native long createContext(
            final long modelPtr,
            final int contextSize,
            final int batchSize,
            final int uBatchSize
    );

    /**
     * Frees a previously created llama.cpp context.
     *
     * @param ctxPtr pointer returned by
     * {@link #createContext(long, int, int, int)}
     */
    public native void freeContext(final long ctxPtr);

    /**
     * Runs encoder inference using a request-owned context.
     *
     * @param modelPtr pointer to the loaded model
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param applyTemplate whether to apply the model's chat template
     * @param withEmbeddings whether to include encoder embeddings with decoded text
     * @param decode whether to run the decoder after encoding
     * @return JSON encoder response
     * @throws IllegalArgumentException if inputs are invalid or the model lacks
     *         a requested encoder or decoder
     * @throws IllegalStateException if encoder inference fails
     */
    public native String encodeChat(
            final long modelPtr,
            final ChatParams params,
            final List<ChatMessage> messages,
            final boolean applyTemplate,
            final boolean withEmbeddings,
            final boolean decode
    );

    /**
     * Runs a named classifier over token embeddings.
     *
     * @param type classifier identifier
     * @param embeddings token-by-dimension embedding matrix
     * @return classifier result as JSON
     * @throws IllegalArgumentException if the classifier or embeddings are invalid
     * @throws IllegalStateException if classifier inference fails
     */
    public native String classifyEmbeddings(
            final String type,
            final float[][] embeddings
    );
}

package com.ememisya.llamacpp.jni;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * JNI bridge for interacting with the native llama.cpp library.
 *
 * <p>
 * This class exposes low-level native methods for:
 * <ul>
 * <li>Backend initialization and shutdown</li>
 * <li>Model loading and unloading</li>
 * <li>Generation and encoding with request-owned contexts</li>
 * <li>Prompt token counting</li>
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

    /** Optional observer for changes in model and context allocations. */
    private static volatile Runnable memoryListener;

    /**
     * Samples resident process memory for the browser monitor.
     *
     * @return the backend process's resident memory in bytes, or -1 if unavailable
     */
    public static native long getResidentMemoryBytes();

    /**
     * Registers the observer notified after native allocations change.
     *
     * @param listener callback to notify after native memory changes
     */
    public static void setMemoryListener(final Runnable listener) {
        memoryListener = listener;
    }

    /** Notifies the observer after native model or context memory changes. */
    private static void memoryChanged() {
        final Runnable listener = memoryListener;
        if (listener != null) {
            listener.run();
        }
    }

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
        return loadModelFile(modelPath == null ? null : modelPath.getBytes(StandardCharsets.UTF_8), gpuLayers, false, false);
    }

    /**
     * Loads the image prompt model with the image pipeline's VRAM budget.
     * @param path prompt upsampler path
     * @param layers requested GPU layers or -1 for automatic sizing
     * @return pointer to the loaded model
     */
    public long loadPromptUpsampler(final String path, final int layers) {
        return loadModelFile(path.getBytes(StandardCharsets.UTF_8), layers, false, true);
    }

    /**
     * Loads the vocabulary and chat template without allocating model weights.
     *
     * @param modelPath filesystem path to the GGUF model
     * @return pointer usable for counting tokens
     */
    public long loadTokenizer(final String modelPath) {
        return loadModelFile(modelPath == null ? null : modelPath.getBytes(StandardCharsets.UTF_8), 0, true, false);
    }

    /**
     * Passes a filesystem path as standard UTF-8, which llama.cpp expects.
     *
     * @param modelPath UTF-8 path bytes
     * @param gpuLayers number of layers to offload
     * @param vocabOnly whether to skip loading model weights
     * @param fitGpu use available VRAM for automatic offload
     * @return loaded model pointer
     */
    private native long loadModelFile(final byte[] modelPath, final int gpuLayers, final boolean vocabOnly,
            final boolean fitGpu);

    /**
     * Frees a previously loaded model or tokenizer.
     *
     * @param modelPtr pointer returned by {@link #loadModel(String, int)} or {@link #loadTokenizer(String)}
     */
    public native void freeModel(final long modelPtr);

    /**
     * Generates an image, releasing each set of native weights after its stage.
     *
     * @param encoder UTF-8 text encoder path
     * @param model UTF-8 FLUX transformer path
     * @param vae UTF-8 autoencoder path
     * @param prompt UTF-8 scene description
     * @param width output width
     * @param height output height
     * @param steps number of flow map steps
     * @param shift flow schedule shift
     * @param tokenLimit encoder context size
     * @param encoderLayers encoder layers to offload
     * @param modelLayers diffusion layers to offload
     * @param seed initial noise seed
     * @param version transformer generation
     * @param guidance guidance scale
     * @param adapter optional UTF-8 LoRA path
     * @param weight adapter multiplier
     * @param clip optional UTF-8 CLIP-L path
     * @param clipTokens CLIP-L input including BOS and EOS
     * @param capacity maximum graph nodes
     * @param imageToImage initialize the denoising grid from the single attachment
     * @param strength initial image noise fraction
     * @param negativePrompt optional UTF-8 negative conditioning
     * @param onStep receives zero at denoising start and each completed step count
     * @param t5Tokenizer standard T5 tokenizer JSON for a safetensors encoder
     * @param references ordered arrays of width, height and RGB pixels
     * @return packed RGB pixels in row-major order
     */
    public native int[] generateImage(final byte[] encoder, final byte[] model, final byte[] vae,
            final byte[] prompt, final int width, final int height, final int steps, final float shift, final int tokenLimit,
            final int encoderLayers, final int modelLayers, final int seed,
            final int version, final float guidance, final byte[] adapter, final float weight,
            final byte[] clip, final int[] clipTokens, final int[][] references,
            final byte[] t5Tokenizer, final int capacity, final boolean imageToImage, final float strength, final byte[] negativePrompt,
            final IntConsumer onStep);

    /**
     * Generates chat text or Parler audio with a request-owned context.
     *
     * @param modelPtr pointer to the loaded model
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param embeddings optional speech conditioning
     * @return generated text or base64-encoded audio
     * @throws IllegalArgumentException if inputs are invalid or unsupported
     * @throws IllegalStateException if native generation fails
     */
    public String generateChat(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final float[][] embeddings) {
        return new String(generateReply(modelPtr, params, messages, embeddings, null, 1.0f), StandardCharsets.UTF_8);
    }

    /**
     * Generates a complete speech clip with optional voice conditioning.
     *
     * @param modelPtr loaded speech model
     * @param params context and sampler settings
     * @param messages spoken text
     * @param embeddings optional T5 conditioning
     * @param repeatPenalty repetition penalty for audio codebook tokens
     * @return base64-encoded signed 16-bit PCM
     */
    public String generateSpeech(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final float[][] embeddings, final float repeatPenalty) {
        return new String(generateReply(modelPtr, params, messages, embeddings, null, repeatPenalty),
                StandardCharsets.UTF_8);
    }

    /**
     * Renders and trims a single clip of a server-assembled Parler reply.
     *
     * @param modelPtr loaded Parler model
     * @param params generation settings shared by all clips
     * @param messages spoken text for this clip
     * @param embeddings optional conditioning for this clip
     * @param playSteps decoder steps between codec chunks
     * @param stride overlap in PCM samples, or -1 to calculate it automatically
     * @param repeatPenalty repetition penalty for audio codebook tokens
     * @return base64-encoded signed 16-bit PCM
     */
    public native String generateParlerClip(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final float[][] embeddings,
            final int playSteps, final int stride, final float repeatPenalty);

    /**
     * Estimates a safe context count for the configured Parler memory budget.
     *
     * @param modelPtr resident Parler model
     * @param params context and decoder settings
     * @param budgetMiB target for total device memory use
     * @param requested maximum user-configured concurrency
     * @param playSteps codec chunk size, or zero for one full clip
     * @param stride codec overlap, or -1 for automatic overlap
     * @return estimated number of contexts that fit, with at least one attempt
     */
    public native int estimateParlerConcurrency(final long modelPtr, final ChatParams params, final int budgetMiB,
            final int requested, final int playSteps, final int stride);

    /**
     * Generates chat text while publishing newly generated UTF-8 bytes.
     *
     * @param modelPtr pointer to the loaded model
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param onPiece receives token bytes, which may split a UTF-8 character
     * @return generated text
     */
    public String generateChatWithPreview(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final Consumer<byte[]> onPiece) {
        return new String(generateReply(modelPtr, params, messages, null, onPiece, 1.0f), StandardCharsets.UTF_8);
    }

    /**
     * Runs generation and returns UTF-8 bytes for Java to decode.
     * @param modelPtr pointer to the loaded model
     * @param params inference settings
     * @param messages prompt messages
     * @param embeddings optional speech conditioning
     * @param onPiece optional callback for generated text bytes
     * @param repeatPenalty repetition penalty for audio codebook tokens
     * @return full response bytes
     */
    private native byte[] generateReply(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final float[][] embeddings, final Consumer<byte[]> onPiece,
            final float repeatPenalty);

    /**
     * Counts the tokens in a formatted prompt using the loaded model's vocabulary.
     *
     * @param modelPtr pointer to the loaded model
     * @param messages prompt messages
     * @return number of tokens after tokenization
     * @throws IllegalArgumentException if the prompt is invalid
     * @throws IllegalStateException if token counting fails
     */
    public native int countChatTokens(final long modelPtr, final List<ChatMessage> messages);

    /**
     * Encodes browser input after checking its context budget.
     * @param modelPtr loaded encoder model
     * @param params context and batch settings
     * @param messages prompt messages
     * @param truncate whether the user approved shortening encoder input
     * @return JSON encoder response
     * @throws EncoderContextLimitException when input is too long and truncation needs approval
     */
    public native String encodeChat(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final boolean truncate);

    /**
     * Runs GoEmotion over token embeddings.
     *
     * @param embeddings token-by-dimension embedding matrix
     * @return classifier result as JSON
     * @throws IllegalArgumentException if the classifier or embeddings are invalid
     * @throws IllegalStateException if classifier inference fails
     */
    public native String classifyEmbeddings(final float[][] embeddings);
}

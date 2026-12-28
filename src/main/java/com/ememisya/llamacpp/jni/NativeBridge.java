package com.ememisya.llamacpp.jni;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Operations supported by both the JNI entry point and a session worker. */
public interface NativeBridge {
    /** See {@link LlamaCpp#initBackend}. */
    void initBackend();

    /**
     * See {@link LlamaCpp#setLogLevel}.
     * @param logLevel Log level for ggml
     */
    void setLogLevel(final String logLevel);

    /** See {@link LlamaCpp#freeBackend}. */
    void freeBackend();

    /**
     * See {@link LlamaCpp#loadModel}.
     * @param modelPath filesystem path to the GGUF model
     * @param gpuLayers number of layers to offload to GPU (0 = CPU only)
     * @return pointer to the loaded model
     */
    long loadModel(final String modelPath, final int gpuLayers);

    /**
     * See {@link LlamaCpp#loadPromptUpsampler}.
     * @param path prompt upsampler path
     * @param layers requested GPU layers or -1 for automatic sizing
     * @return pointer to the loaded model
     */
    long loadPromptUpsampler(final String path, final int layers);

    /**
     * See {@link LlamaCpp#loadTokenizer}.
     * @param modelPath filesystem path to the GGUF model
     * @return pointer usable for counting tokens
     */
    long loadTokenizer(final String modelPath);

    /**
     * See {@link LlamaCpp#freeModel}.
     * @param modelPtr pointer returned by {@link #loadModel(String, int)} or {@link #loadTokenizer(String)}
     */
    void freeModel(final long modelPtr);

    /**
     * See {@link LlamaCpp#generateImage}.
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
     * @param references ordered arrays of width, height and RGB pixels
     * @param t5Tokenizer standard T5 tokenizer JSON for a safetensors encoder
     * @param capacity maximum graph nodes
     * @param imageToImage initialize the denoising grid from the single attachment
     * @param strength initial image noise fraction
     * @param negativePrompt optional UTF-8 negative conditioning
     * @param onStep receives zero at denoising start and each completed step count
     * @return packed RGB pixels in row-major order
     */
    int[] generateImage(final byte[] encoder, final byte[] model, final byte[] vae,
            final byte[] prompt, final int width, final int height, final int steps, final float shift, final int tokenLimit,
            final int encoderLayers, final int modelLayers, final int seed,
            final int version, final float guidance, final byte[] adapter, final float weight,
            final byte[] clip, final int[] clipTokens, final int[][] references,
            final byte[] t5Tokenizer, final int capacity, final boolean imageToImage, final float strength, final byte[] negativePrompt,
            final IntConsumer onStep);

    /**
     * See {@link LlamaCpp#generateChat}.
     * @param modelPtr pointer to the loaded model
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param embeddings reserved for compatibility, must be null for text
     * @return generated text
     */
    String generateChat(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final float[][] embeddings);

    /**
     * See {@link LlamaCpp#loadProjector}.
     * @param path registered audio projector GGUF
     * @param type representation supported by the selected speech model
     * @param offload whether to prefer GPU weights
     * @return native projector handle shared by concurrent speech contexts
     */
    long loadProjector(final String path, final SpeechOptions.Representation type, final boolean offload);

    /**
     * See {@link LlamaCpp#freeProjector}.
     * @param pointer handle returned by loadProjector 
     */
    void freeProjector(long pointer);

    /**
     * See {@link LlamaCpp#generateSpeech}.
     * @param modelPtr loaded speech model
     * @param params context and generation settings
     * @param messages text to speak
     * @param embeddings optional speech conditioning
     * @param options representation-specific generation settings
     * @return base64 signed 16-bit little-endian PCM
     */
    String generateSpeech(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final float[][] embeddings, final SpeechOptions options);

    /**
     * See {@link LlamaCpp#estimateSpeechConcurrency}.
     * @param modelPtr resident speech model
     * @param params context and decoder settings
     * @param budgetMiB target for total device memory use
     * @param requested maximum user-configured concurrency
     * @param playSteps codec chunk size, or zero for one full clip
     * @param stride codec overlap, or -1 for automatic overlap
     * @return estimated number of contexts that fit, with at least one attempt
     */
    int estimateSpeechConcurrency(final long modelPtr, final ChatParams params, final int budgetMiB,
            final int requested, final int playSteps, final int stride);

    /**
     * See {@link LlamaCpp#generateChatWithPreview}.
     * @param modelPtr pointer to the loaded model
     * @param params context and sampler settings
     * @param messages prompt messages
     * @param onPiece receives token bytes, which may split a UTF-8 character
     * @return generated text
     */
    String generateChatWithPreview(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final Consumer<byte[]> onPiece);

    /**
     * See {@link LlamaCpp#countChatTokens}.
     * @param modelPtr pointer to the loaded model
     * @param messages prompt messages
     * @return number of tokens after tokenization
     */
    int countChatTokens(final long modelPtr, final List<ChatMessage> messages);

    /**
     * See {@link LlamaCpp#encodeChat}.
     * @param modelPtr loaded encoder model
     * @param params context and batch settings
     * @param messages prompt messages
     * @param truncate whether the user approved shortening encoder input
     * @return JSON encoder response
     */
    String encodeChat(final long modelPtr, final ChatParams params,
            final List<ChatMessage> messages, final boolean truncate);

    /**
     * See {@link LlamaCpp#classifyEmbeddings}.
     * @param embeddings token-by-dimension embedding matrix
     * @return classifier result as JSON
     */
    String classifyEmbeddings(final float[][] embeddings);
}

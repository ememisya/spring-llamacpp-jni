package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.TtsParams;
import com.ememisya.llamacpp.domain.VoiceSample;
import com.ememisya.llamacpp.jni.NativeBridge;
import com.ememisya.llamacpp.jni.SpeechOptions;
import java.util.List;

/** Speech backends share admission, cancellation, ordered playback and a mono PCM transport. */
enum SpeechEngine {
    /** Delayed codebooks with optional T5 conditioning. */
    CODEBOOKS(44_100, null, null),
    /** Continuous latents with an audio projector. */
    CONTINUOUS(24_000, FeatureSlot.POCKET_TTS_PROJECTOR, SpeechOptions.Representation.CONTINUOUS),
    /** Semantic and residual codes with a waveform decoder. */
    RESIDUAL(24_000, FeatureSlot.QWEN3_TTS_PROJECTOR, SpeechOptions.Representation.RESIDUAL);

    /** PCM samples per second returned by this backend. */
    final int sampleRate;

    /** Whether this backend can use T5 speech descriptions. */
    final boolean descriptions;

    /** Required audio module slot, or null for the optional T5 encoder. */
    final FeatureSlot projector;

    /** Representation supplied by the companion GGUF, if applicable. */
    private final SpeechOptions.Representation projection;

    /**
     * @param sampleRate PCM samples per second
     * @param projector required audio module, if applicable
     * @param projection projected audio representation, or null for delayed codebooks
     */
    SpeechEngine(final int sampleRate, final FeatureSlot projector, final SpeechOptions.Representation projection) {
        this.sampleRate = sampleRate;
        this.projector = projector;
        this.descriptions = projector == null;
        this.projection = projection;
    }

    /**
     * @param budgetMiB configured GPU memory target
     * @param contextSize configured context tokens
     * @param maxTokens configured generation limit
     * @param batchSize maximum batch size
     * @param microBatchSize maximum micro-batch size
     * @param playSteps decoder steps per chunk
     * @param stride codec overlap in samples
     */
    record MemoryPlan(int budgetMiB, int contextSize, int maxTokens, int batchSize, int microBatchSize,
            int playSteps, int stride) {
        /**
         * @param llama native bridge
         * @param pointer pinned model
         * @param params generation settings
         * @param limit requested context limit
         * @return number of contexts within the budget
         */
        int capacity(final NativeBridge llama, final long pointer, final ChatParams params, final int limit) {
            return llama.estimateSpeechConcurrency(pointer, params, budgetMiB, limit, playSteps, stride);
        }
    }

    /**
     * @param tts speech settings
     * @param params generation profile
     * @param stream whether the server will assemble all clips
     * @return GPU sizing inputs, or null to use fixed concurrency
     */
    MemoryPlan memoryPlan(final TtsParams tts, final ChatParams params, final boolean stream) {
        final Integer budget = tts.gpuMemoryBudgetMiB();
        if (budget == null) {
            return null;
        }
        final boolean windowed = this == CODEBOOKS && stream;
        return new MemoryPlan(budget, params.getContextSize(), params.getMaxTokens(), params.getBatchSize(),
                params.getuBatchSize(),
                windowed ? playSteps(tts) : 0, windowed ? stride(tts) : -1);
    }

    /**
     * @param model catalog registration
     * @return backend for this registration
     */
    static SpeechEngine forModel(final ModelEntry model) {
        return switch (model.getPurpose()) {
            case TTS -> CODEBOOKS;
            case POCKET_TTS -> CONTINUOUS;
            case QWEN3_TTS -> RESIDUAL;
            default -> throw new IllegalArgumentException("Select a text-to-speech model");
        };
    }

    /**
     * @param tts speech settings
     * @return Parler frames per codec window
     */
    private static int playSteps(final TtsParams tts) {
        return tts.playSteps() == null ? 10 : tts.playSteps();
    }

    /**
     * @param tts speech settings
     * @return Parler overlap or -1 for automatic sizing
     */
    private static int stride(final TtsParams tts) {
        return tts.stride() == null ? -1 : tts.stride();
    }

    /**
     * @param purpose role assigned to a projector file
     * @return expected GGUF audio representation
     */
    static SpeechOptions.Representation representation(final ModelPurpose purpose) {
        for (final SpeechEngine engine : values()) {
            if (engine.projector != null && engine.projector.purpose == purpose) {
                return engine.projection;
            }
        }
        throw new IllegalArgumentException("Select an audio projector");
    }

    /**
     * @param catalog working registrations
     * @param model selected speech registration
     * @return recording shared by all clips of this request, or null for the built-in voice
     */
    byte[] sample(final ModelCatalogService catalog, final ModelEntry model) {
        final VoiceSample sample = projector == null ? null : catalog.voiceSample(model.getId());
        return sample == null ? null : sample.audio();
    }

    /**
     * @param pointer pinned projector, or zero for codebooks
     * @param sample optional recording
     * @param tts clip settings
     * @param stream whether the server will assemble all clips
     * @return native options for the admitted clip
     */
    SpeechOptions options(final long pointer, final byte[] sample, final TtsParams tts, final boolean stream) {
        if (projection == null) {
            return new SpeechOptions.Codebooks(stream ? playSteps(tts) : 0,
                    stream ? stride(tts) : -1, tts.repeatPenalty());
        }
        return new SpeechOptions.Projected(projection, pointer, sample);
    }

    /**
     * @param llama native bridge
     * @param pointer native model pointer
     * @param params generation profile
     * @param messages clip text
     * @param voice optional T5 voice embeddings
     * @param options speech settings resolved for this request
     * @return base64 signed 16-bit little-endian PCM
     */
    String render(final NativeBridge llama, final long pointer, final ChatParams params,
            final List<ChatMessage> messages, final float[][] voice, final SpeechOptions options) {
        if (!descriptions && voice != null) {
            throw new IllegalArgumentException("This speech model does not support T5 embeddings");
        }
        return llama.generateSpeech(pointer, params, messages, voice, options);
    }
}

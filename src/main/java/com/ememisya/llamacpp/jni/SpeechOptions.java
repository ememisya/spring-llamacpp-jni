package com.ememisya.llamacpp.jni;

/** Settings for the model's audio representation, independent of the playback mode. */
public sealed interface SpeechOptions {

    /**
     * @param playSteps steps per codec window, or zero to decode the entire clip
     * @param stride overlap in samples, or -1 to calculate automatically
     * @param repeatPenalty repetition penalty for codebook tokens
     */
    record Codebooks(int playSteps, int stride, float repeatPenalty) implements SpeechOptions { }

    /**
     * Audio representations with external projector weights.
     */
    enum Representation {
        /** Continuous latent frames. */
        CONTINUOUS,
        /** Semantic and residual audio tokens. */
        RESIDUAL
    }

    /**
     * @param representation audio representation expected by the registered model
     * @param projector pinned native audio projector
     * @param speaker original WAV or MP3 bytes, or null for the model default
     */
    record Projected(Representation representation, long projector, byte[] speaker)
            implements SpeechOptions { }
}

package com.ememisya.llamacpp.model;

/**
 * Lightweight image turn status, readable while the inference worker owns the models.
 *
 * @param stage current phase
 * @param step completed denoising steps
 * @param totalSteps configured denoising steps, zero until known
 */
public record ImageProgress(Stage stage, int step, int totalSteps) {

    /** Phases reported to the browser in execution order. */
    public enum Stage {
        /** Waiting for the inference worker. */
        QUEUED,
        /** Loading inputs and freeing resident models. */
        PREPARING,
        /** Running the optional upsampler. */
        EXPANDING_PROMPT,
        /** Encoding conditioning inputs and loading the transformer. */
        ENCODING,
        /** Running the diffusion loop. */
        DENOISING,
        /** Decoding the latent image and producing the PNG. */
        DECODING,
        /** The turn result is ready to retrieve. */
        COMPLETE
    }

    /**
     * Creates a phase update outside the denoising loop.
     * @param stage current phase
     */
    public ImageProgress(final Stage stage) {
        this(stage, 0, 0);
    }
}

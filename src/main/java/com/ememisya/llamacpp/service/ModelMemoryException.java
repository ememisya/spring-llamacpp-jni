package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.jni.NativeMemoryException;

/** Reports which model ran out of memory and whether its weights were already loaded. */
public class ModelMemoryException extends IllegalStateException {

    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** Identifies the part of inference that failed to allocate memory. */
    public enum Stage {
        /** Model weights are being loaded. */
        WEIGHTS,
        /** Inference buffers are being prepared or used. */
        CONTEXT
    }

    /** Registration ID of the model that needed memory. */
    private final Long modelId;

    /** Display name of the affected model. */
    private final String modelLabel;

    /** Allocation phase. */
    private final Stage stage;

    /** Number of active Parler contexts when the allocation could be retried with fewer. */
    private final int concurrentSpeechContexts;

    /**
     * Records an allocation failure without a speech concurrency recommendation.
     *
     * @param modelId registration ID of the model being used
     * @param modelLabel display name of the model being used
     * @param stage where memory ran out
     * @param concurrent whether other feature weights were being kept resident
     * @param cause native allocation failure
     */
    ModelMemoryException(final Long modelId, final String modelLabel, final Stage stage, final boolean concurrent,
            final NativeMemoryException cause) {
        this(modelId, modelLabel, stage, concurrent, 0, cause);
    }

    /**
     * Captures the model and peak speech load for a failed allocation.
     *
     * @param modelId registration ID
     * @param modelLabel model display name
     * @param stage allocation phase
     * @param concurrent whether companion model weights were resident
     * @param concurrentSpeechContexts peak active Parler contexts for this request's group
     * @param cause native allocation failure
     */
    ModelMemoryException(final Long modelId, final String modelLabel, final Stage stage, final boolean concurrent,
            final int concurrentSpeechContexts, final NativeMemoryException cause) {
        super(describe(modelLabel, stage, concurrent), cause);
        this.modelId = modelId;
        this.modelLabel = modelLabel;
        this.stage = stage;
        this.concurrentSpeechContexts = concurrentSpeechContexts;
    }

    /**
     * Identifies the registration whose allocation failed.
     *
     * @return registration ID of the affected model
     */
    public Long getModelId() {
        return modelId;
    }

    /**
     * Names the model in browser diagnostics.
     *
     * @return display name of the affected model
     */
    public String getModelLabel() {
        return modelLabel;
    }

    /**
     * Distinguishes loading failures from inference buffer failures.
     *
     * @return allocation phase
     */
    public Stage getStage() {
        return stage;
    }

    /**
     * Reports the concurrency threshold used to decide whether a retry can help.
     *
     * @return number of concurrent contexts, or zero if lowering concurrency cannot help
     */
    public int getConcurrentSpeechContexts() {
        return concurrentSpeechContexts;
    }

    /**
     * Selects recovery guidance for the allocation phase and resident weights.
     *
     * @param label display name of affected model
     * @param stage allocation phase
     * @param concurrent whether other weights were resident
     * @return user-facing explanation and relevant setting
     */
    private static String describe(final String label, final Stage stage, final boolean concurrent) {
        if (stage == Stage.CONTEXT) {
            return "Ran out of memory creating or running the inference context for " + label
                    + ". A smaller context or batch size may help."
                    + (concurrent ? " You can also try a load order that keeps fewer models in memory." : "");
        }
        return "Ran out of memory loading the model weights for " + label
                + ". Context size only affects inference after the weights load."
                + (concurrent ? " Try a load order that keeps fewer models in memory." : "")
                + " If the model cannot load on its own, try a smaller model or fewer GPU layers.";
    }
}

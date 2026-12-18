package com.ememisya.llamacpp.jni;

/** Reports the real token budget so the browser can ask how to proceed. */
public class EncoderContextLimitException extends RuntimeException {

    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** Tokenized input length, including model special tokens. */
    private final int promptTokens;

    /** Effective context size for the current request. */
    private final int contextSize;

    /** Model's trained context size, or zero when unknown. */
    private final int modelContextSize;

    /**
     * Records the input length and both context limits for the retry decision.
     *
     * @param promptTokens tokenized input length
     * @param contextSize effective context size
     * @param modelContextSize trained context size, if known
     */
    public EncoderContextLimitException(final int promptTokens, final int contextSize, final int modelContextSize) {
        super("Encoder input exceeds its context size");
        this.promptTokens = promptTokens;
        this.contextSize = contextSize;
        this.modelContextSize = modelContextSize;
    }

    /**
     * Counts the encoder input including model-specific tokens.
     *
     * @return tokenized input length
     */
    public int getPromptTokens() {
        return promptTokens;
    }

    /**
     * Reads the context budget for this inference attempt.
     *
     * @return effective context size
     */
    public int getContextSize() {
        return contextSize;
    }

    /**
     * Reads the encoder's trained limit when available.
     *
     * @return trained context size, or zero
     */
    public int getModelContextSize() {
        return modelContextSize;
    }
}

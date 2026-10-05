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

    /** @return tokenized input length */
    public int getPromptTokens() {
        return promptTokens;
    }

    /** @return effective context size */
    public int getContextSize() {
        return contextSize;
    }

    /** @return trained context size, or zero */
    public int getModelContextSize() {
        return modelContextSize;
    }
}

package com.ememisya.llamacpp.service;

/**
 * @param playSteps decoder steps between codec chunks, or null to use 10
 * @param stride samples held back at chunk boundaries, or null to calculate it automatically
 */
record TtsStreamOptions(Integer playSteps, Integer stride) {

    /** Default chunk size used by ParlerTTSStreamer. */
    public static final int DEFAULT_PLAY_STEPS = 10;

    /** Validates settings before saving them or starting inference. */
    TtsStreamOptions {
        if (playSteps != null && playSteps <= 0) {
            throw new IllegalArgumentException("Parler play_steps must be a positive integer");
        }
        if (stride != null && stride < 0) {
            throw new IllegalArgumentException("Parler stride must be a nonnegative integer");
        }
    }

    /** @return effective number of decoder steps between chunks */
    public int effectivePlaySteps() {
        return playSteps == null ? DEFAULT_PLAY_STEPS : playSteps;
    }
}

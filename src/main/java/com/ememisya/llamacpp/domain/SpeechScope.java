package com.ememisya.llamacpp.domain;

/** Text unit processed by a speech stage. */
public enum SpeechScope {
    /** Process one sentence at a time. */
    PER_SENTENCE,
    /** Process the full reply together. */
    PER_RESPONSE
}

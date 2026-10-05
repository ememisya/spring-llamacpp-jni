package com.ememisya.llamacpp.domain;

/** How the feature models share inference memory. */
public enum FeatureLoadOrder {
    /** Load the encoders and Parler together. */
    CONCURRENT,
    /** Load both encoders together, then replace them with Parler. */
    ENCODERS_FIRST,
    /** Load GoEmotions, T5, and Parler individually. */
    SEQUENTIAL
}

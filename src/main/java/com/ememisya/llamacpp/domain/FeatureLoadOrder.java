package com.ememisya.llamacpp.domain;

/** How the feature models share inference memory. */
public enum FeatureLoadOrder {
    /** Load the encoders and the speech model together. */
    CONCURRENT,
    /** Load GoEmotions and T5 together before the speech model. */
    ENCODERS_FIRST,
    /** Release each stage before the next. A projector and its decoder form one stage. */
    SEQUENTIAL
}

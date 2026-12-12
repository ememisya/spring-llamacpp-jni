package com.ememisya.llamacpp.domain;

/** Application features that can use a registered model. */
public enum ModelPurpose {
    /** Text generation. */
    CHAT,
    /** GoEmotions encoder. */
    BERT_ENCODER,
    /** Speech description encoder. */
    T5_ENCODER,
    /** Parler speech decoder. */
    TTS,
    /** Conversation compaction. */
    SUMMARY
}

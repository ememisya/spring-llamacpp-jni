package com.ememisya.llamacpp.model;

/**
 * Public application settings needed by the frontend.
 *
 * @param featureSlots configured model indexes for specialized features
 * @param ttsDescription Parler description template used for emotion conditioning
 * @param ttsSettings optional Parler sampling overrides
 */
public record ApplicationConfigModel(
        FeatureSlots featureSlots,
        String ttsDescription,
        TtsSettings ttsSettings) {

    /**
     * Model indexes assigned to specialized features.
     *
     * @param bertEncoderSlot model index for the BERT encoder
     * @param t5EncoderSlot model index for the T5 encoder
     * @param ttsModelSlot model index for Parler TTS
     */
    public record FeatureSlots(
            Integer bertEncoderSlot,
            Integer t5EncoderSlot,
            Integer ttsModelSlot) {
    }

    /**
     * Optional context and sampling overrides applied only to Parler TTS
     * requests.
     *
     * @param contextLength configured Parler context length, or {@code null}
     *        to use the current chat setting
     * @param batchSize configured Parler batch size, or {@code null} to use
     *        the current chat setting
     * @param uBatchSize configured Parler micro-batch size, or {@code null}
     *        to use the current chat setting
     * @param temperature configured Parler temperature, or {@code null} to use
     *        the current chat setting
     * @param topK configured Parler top-k value, or {@code null} to use the
     *        current chat setting
     * @param maxTokens configured audio decoder step limit, or {@code null}
     *        to use the current chat setting
     * @param minP configured minimum probability threshold, or {@code null}
     *        to use the current chat setting
     * @param rngSeed configured random seed, or {@code null} to use the
     *        current chat setting
     */
    public record TtsSettings(
            Integer contextLength,
            Integer batchSize,
            Integer uBatchSize,
            Float temperature,
            Integer topK,
            Integer maxTokens,
            Float minP,
            Integer rngSeed) {
    }
}

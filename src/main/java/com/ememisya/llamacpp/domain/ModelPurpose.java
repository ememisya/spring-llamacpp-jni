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
    /** Pocket TTS continuous speech model with an audio projector. */
    POCKET_TTS,
    /** Qwen3-TTS backbone with residual audio codebooks. */
    QWEN3_TTS,
    /** Pocket TTS audio encoder and decoder. */
    POCKET_TTS_PROJECTOR,
    /** Qwen3-TTS speaker encoder and waveform decoder. */
    QWEN3_TTS_PROJECTOR,
    /** Conversation compaction. */
    SUMMARY,
    /** Describes the current conversation as an image prompt. */
    SCENE_PROMPT,
    /** Qwen3-VL text conditioning for image generation. */
    FLUX_ENCODER,
    /** FLUX.3 diffusion transformer. */
    FLUX,
    /** FLUX autoencoder decoder in safetensors format. */
    FLUX_VAE,
    /** FLUX.1 dev diffusion transformer. */
    FLUX_1,
    /** FLUX.2 dev diffusion transformer. */
    FLUX_2,
    /** FLUX.2 Klein distilled transformer, 4B or 9B. */
    FLUX_2_KLEIN,
    /** FLUX.2 Klein Base transformer, 4B or 9B. */
    FLUX_2_KLEIN_BASE,
    /** FLUX.3 Image Klein Base transformer. */
    FLUX_3_KLEIN_BASE,
    /** Qwen3 4B or 8B for FLUX.2 Klein. */
    FLUX_QWEN,
    /** CLIP-L text encoder. */
    FLUX_CLIP,
    /** T5-XXL text encoder. */
    FLUX_T5,
    /** Mistral Small 3.2 text encoder. */
    FLUX_MISTRAL,
    /** FLUX.1 autoencoder. */
    FLUX_1_VAE,
    /** FLUX prompt upsampler. */
    FLUX_PUP,
    /** FLUX LoRA adapter. */
    FLUX_LORA;

    /** @return selected FLUX version, or zero for other roles */
    public int fluxVersion() {
        return switch (this) {
            case FLUX_1 -> 1;
            case FLUX_2, FLUX_2_KLEIN, FLUX_2_KLEIN_BASE -> 2;
            case FLUX, FLUX_3_KLEIN_BASE -> 3;
            default -> 0;
        };
    }

    /** @return maximum number of attached images for this transformer */
    public int maxInputImages() {
        return switch (this) {
            case FLUX_1 -> 1;
            case FLUX_2_KLEIN, FLUX_2_KLEIN_BASE -> 4;
            case FLUX_2, FLUX, FLUX_3_KLEIN_BASE -> 10;
            default -> 0;
        };
    }

    /** @return whether the speech backend uses a companion GGUF and a reference recording */
    public boolean usesAudioProjector() {
        return this == POCKET_TTS || this == QWEN3_TTS;
    }

    /** @return whether the weights are consumed by the speech graphs */
    public boolean isAudioProjector() {
        return this == POCKET_TTS_PROJECTOR || this == QWEN3_TTS_PROJECTOR;
    }

    /** @return shared speech or transformer slot or the registration's dedicated role */
    public ModelPurpose slotPurpose() {
        if (usesAudioProjector()) {
            return TTS;
        }
        return fluxVersion() == 0 ? this : FLUX;
    }

    /** @return whether the model supports an explicit negative prompt */
    public boolean isKleinBase() {
        return this == FLUX_2_KLEIN_BASE || this == FLUX_3_KLEIN_BASE;
    }

    /** @return whether the registration is used only by the image pipeline */
    public boolean isImage() {
        return this == SCENE_PROMPT || isFlux();
    }

    /** @return whether the registration uses FLUX loading defaults */
    public boolean isFlux() {
        return switch (this) {
            case FLUX_QWEN, FLUX_ENCODER, FLUX_VAE, FLUX_1_VAE,
                    FLUX_CLIP, FLUX_T5, FLUX_MISTRAL, FLUX_PUP, FLUX_LORA -> true;
            default -> fluxVersion() != 0;
        };
    }
}

package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.FeatureLoadOrder;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.SpeechScope;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** Binds each request field to its model role and managed association. */
enum FeatureSlot {
    /** Emotion classifier. */
    BERT_ENCODER(ModelPurpose.BERT_ENCODER, FeatureSlotsRequest::bertModelId,
            FeatureSlots::getBertModel, FeatureSlots::setBertModel),
    /** Speech conditioning encoder. */
    T5_ENCODER(ModelPurpose.T5_ENCODER, FeatureSlotsRequest::t5ModelId,
            FeatureSlots::getT5Model, FeatureSlots::setT5Model),
    /** Speech decoder. */
    TTS(ModelPurpose.TTS, FeatureSlotsRequest::ttsModelId,
            FeatureSlots::getTtsModel, FeatureSlots::setTtsModel),
    /** Pocket TTS audio projector. */
    POCKET_TTS_PROJECTOR(ModelPurpose.POCKET_TTS_PROJECTOR, FeatureSlotsRequest::pocketTtsProjectorId,
            FeatureSlots::getPocketTtsProjector, FeatureSlots::setPocketTtsProjector),
    /** Qwen3-TTS audio projector. */
    QWEN3_TTS_PROJECTOR(ModelPurpose.QWEN3_TTS_PROJECTOR, FeatureSlotsRequest::qwen3TtsProjectorId,
            FeatureSlots::getQwen3TtsProjector, FeatureSlots::setQwen3TtsProjector),
    /** Optional chat summary model. */
    SUMMARY(ModelPurpose.SUMMARY, FeatureSlotsRequest::summaryModelId,
            FeatureSlots::getSummaryModel, FeatureSlots::setSummaryModel),
    /** Optional chat model for Draw Scene. */
    SCENE_PROMPT(ModelPurpose.SCENE_PROMPT, FeatureSlotsRequest::scenePromptModelId,
            FeatureSlots::getScenePromptModel, FeatureSlots::setScenePromptModel),
    /** FLUX.3 Qwen3-VL encoder. */
    FLUX_ENCODER(ModelPurpose.FLUX_ENCODER, FeatureSlotsRequest::fluxEncoderId,
            FeatureSlots::getFluxEncoder, FeatureSlots::setFluxEncoder),
    /** Active transformer across all image families. */
    FLUX(ModelPurpose.FLUX, FeatureSlotsRequest::fluxModelId,
            FeatureSlots::getFluxModel, FeatureSlots::setFluxModel),
    /** FLUX.2 and FLUX.3 autoencoder. */
    FLUX_VAE(ModelPurpose.FLUX_VAE, FeatureSlotsRequest::fluxVaeId,
            FeatureSlots::getFluxVae, FeatureSlots::setFluxVae),
    /** FLUX.1 CLIP pooler. */
    FLUX_CLIP(ModelPurpose.FLUX_CLIP, FeatureSlotsRequest::fluxClipId,
            FeatureSlots::getFluxClip, FeatureSlots::setFluxClip),
    /** FLUX.1 T5-XXL encoder. */
    FLUX_T5(ModelPurpose.FLUX_T5, FeatureSlotsRequest::fluxT5Id,
            FeatureSlots::getFluxT5, FeatureSlots::setFluxT5),
    /** FLUX.2 dev encoder. */
    FLUX_MISTRAL(ModelPurpose.FLUX_MISTRAL, FeatureSlotsRequest::fluxMistralId,
            FeatureSlots::getFluxMistral, FeatureSlots::setFluxMistral),
    /** FLUX.2 Klein encoder. */
    FLUX_QWEN(ModelPurpose.FLUX_QWEN, FeatureSlotsRequest::fluxQwenId,
            FeatureSlots::getFluxQwen, FeatureSlots::setFluxQwen),
    /** FLUX.1 autoencoder. */
    FLUX_1_VAE(ModelPurpose.FLUX_1_VAE, FeatureSlotsRequest::flux1VaeId,
            FeatureSlots::getFlux1Vae, FeatureSlots::setFlux1Vae),
    /** Optional prompt upsampler. */
    FLUX_PUP(ModelPurpose.FLUX_PUP, FeatureSlotsRequest::fluxPupId,
            FeatureSlots::getFluxPup, FeatureSlots::setFluxPup),
    /** Optional image adapter. */
    FLUX_LORA(ModelPurpose.FLUX_LORA, FeatureSlotsRequest::fluxLoraId,
            FeatureSlots::getFluxLora, FeatureSlots::setFluxLora);

    /** Role accepted by this association. */
    final ModelPurpose purpose;
    /** Selected ID in a request. */
    final Function<FeatureSlotsRequest, Long> selected;
    /** Current model association. */
    final Function<FeatureSlots, ModelEntry> read;
    /** Updates the managed association. */
    final BiConsumer<FeatureSlots, ModelEntry> assign;

    /**
     * @param purpose role used during registration and validation
     * @param selected request field
     * @param read association getter
     * @param assign association setter
     */
    FeatureSlot(final ModelPurpose purpose, final Function<FeatureSlotsRequest, Long> selected,
            final Function<FeatureSlots, ModelEntry> read, final BiConsumer<FeatureSlots, ModelEntry> assign) {
        this.purpose = purpose;
        this.selected = selected;
        this.read = read;
        this.assign = assign;
    }

    /**
     * @param slots configuration to update
     * @param entry newly available model
     */
    static void fillAvailable(final FeatureSlots slots, final ModelEntry entry) {
        final ModelPurpose role = entry.getPurpose().slotPurpose();
        for (final FeatureSlot slot : values()) {
            if (slot.purpose == role && slot != SUMMARY && slot != SCENE_PROMPT && slot.read.apply(slots) == null) {
                slot.assign.accept(slots, entry);
            }
        }
    }

    /**
     * @param slots configuration to detach from the model
     * @param id model changing roles or being removed
     */
    static void clear(final FeatureSlots slots, final Long id) {
        for (final FeatureSlot slot : values()) {
            final ModelEntry entry = slot.read.apply(slots);
            if (entry != null && id.equals(entry.getId())) {
                slot.assign.accept(slots, null);
            }
        }
    }

    /**
     * @param slots managed assignments
     * @param identity resolves working or original registration IDs
     * @return assignments in the requested catalog
     */
    static FeatureSlotsRequest describe(final FeatureSlots slots, final Function<ModelEntry, Long> identity) {
        return request(slots.getEncoderScope(), slots.getTtsScope(), slots.getLoadOrder(), slot -> {
            final ModelEntry entry = slot.read.apply(slots);
            return entry == null ? null : identity.apply(entry);
        });
    }

    /**
     * @param slots saved selection
     * @param identity resolves restored registration IDs
     * @return selection in the working catalog
     */
    static FeatureSlotsRequest remap(final FeatureSlotsRequest slots, final UnaryOperator<Long> identity) {
        return request(slots.encoderScope(), slots.ttsScope(), slots.loadOrder(),
                slot -> identity.apply(slot.selected.apply(slots)));
    }

    /**
     * @param encoder classification scope
     * @param speech speech synthesis scope
     * @param order loading policy
     * @param id resolves the ID for each stage
     * @return feature selection for the API
     */
    private static FeatureSlotsRequest request(final SpeechScope encoder, final SpeechScope speech,
            final FeatureLoadOrder order, final Function<FeatureSlot, Long> id) {
        return new FeatureSlotsRequest(id.apply(BERT_ENCODER), id.apply(T5_ENCODER), id.apply(TTS),
                id.apply(POCKET_TTS_PROJECTOR), id.apply(QWEN3_TTS_PROJECTOR),
                encoder, speech, order, id.apply(SUMMARY), id.apply(SCENE_PROMPT),
                id.apply(FLUX_ENCODER), id.apply(FLUX),
                id.apply(FLUX_VAE), id.apply(FLUX_CLIP), id.apply(FLUX_T5), id.apply(FLUX_MISTRAL),
                id.apply(FLUX_QWEN), id.apply(FLUX_1_VAE), id.apply(FLUX_PUP), id.apply(FLUX_LORA));
    }
}

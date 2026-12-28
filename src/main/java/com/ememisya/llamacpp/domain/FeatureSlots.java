package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

/** Model assignments and speech pipeline settings for a working or saved chat. */
@Entity
@Table(name = "feature_slots")
public class FeatureSlots {
    /** Only working rows have an owner. Saved copies are shared across workspaces. */
    @Column(length = 160, updatable = false, unique = true)
    private String workspace;

    /**
     * Assigns this new working row to the current catalog.
     * @param owner normalized working catalog identifier
     * @return the new working row
     */
    public FeatureSlots forWorkspace(final String owner) {
        workspace = owner;
        return this;
    }


    /** Generated for both working and saved configurations. */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "feature_slots_saved_state")
    @SequenceGenerator(name = "feature_slots_saved_state", sequenceName = "feature_slots_snapshot_seq",
            allocationSize = 1)
    private Integer id;

    /** Selected GoEmotions encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bert_model_id")
    private ModelEntry bertModel;

    /** Selected text encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "t5_model_id")
    private ModelEntry t5Model;

    /** Selected speech decoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tts_model_id")
    private ModelEntry ttsModel;

    /** Selected Pocket TTS audio projector. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pocket_tts_projector_id")
    private ModelEntry pocketTtsProjector;

    /** Selected Qwen3-TTS audio projector. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "qwen3_tts_projector_id")
    private ModelEntry qwen3TtsProjector;

    /** The model used to compact the transcript. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "summary_model_id")
    private ModelEntry summaryModel;

    /** Optional chat model that writes a prompt from the current scene. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scene_prompt_model_id")
    private ModelEntry scenePromptModel;

    /** Selected Qwen3-VL image text encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_encoder_id")
    private ModelEntry fluxEncoder;

    /** Selected FLUX diffusion transformer. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_model_id")
    private ModelEntry fluxModel;

    /** Selected FLUX autoencoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_vae_id")
    private ModelEntry fluxVae;

    /** Selected CLIP-L text encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_clip_id")
    private ModelEntry fluxClip;

    /** Selected T5-XXL text encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_t5_id")
    private ModelEntry fluxT5;

    /** Selected Mistral Small 3.2 text encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_mistral_id")
    private ModelEntry fluxMistral;

    /** Selected Qwen3 text encoder for FLUX.2 Klein. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_qwen_id")
    private ModelEntry fluxQwen;

    /** Selected FLUX.1 autoencoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_1_vae_id")
    private ModelEntry flux1Vae;

    /** Selected FLUX prompt upsampler. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_pup_id")
    private ModelEntry fluxPup;

    /** Selected FLUX LoRA adapter. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "flux_lora_id")
    private ModelEntry fluxLora;

    /** SpeechScope of GoEmotion classification. */
    @Enumerated(EnumType.STRING)
    private SpeechScope encoderScope;

    /** Scope of speech synthesis and optional T5 conditioning. */
    @Enumerated(EnumType.STRING)
    private SpeechScope ttsScope;

    /** Model residency policy for the speech pipeline. */
    @Enumerated(EnumType.STRING)
    private FeatureLoadOrder loadOrder;

    /** Starts with no assignments and the default policies. */
    public FeatureSlots() {
    }

    /**
     * Represents the effective assignments for each feature.
     *
     * @param bertModel selected GoEmotions encoder
     * @param t5Model selected text encoder
     * @param ttsModel selected speech decoder
     */
    public FeatureSlots(final ModelEntry bertModel, final ModelEntry t5Model, final ModelEntry ttsModel) {
        this(bertModel, t5Model, ttsModel, SpeechScope.PER_RESPONSE, SpeechScope.PER_SENTENCE, FeatureLoadOrder.SEQUENTIAL);
    }

    /**
     * Combines the selected registrations with their evaluation and loading policies.
     *
     * @param bertModel selected GoEmotions encoder
     * @param t5Model selected text encoder
     * @param ttsModel selected speech decoder
     * @param encoderScope scope of GoEmotion classification
     * @param ttsScope scope of speech synthesis and optional T5 conditioning
     * @param loadOrder model loading policy
     */
    public FeatureSlots(final ModelEntry bertModel, final ModelEntry t5Model, final ModelEntry ttsModel,
            final SpeechScope encoderScope, final SpeechScope ttsScope, final FeatureLoadOrder loadOrder) {
        this.bertModel = bertModel;
        this.t5Model = t5Model;
        this.ttsModel = ttsModel;
        configure(encoderScope, ttsScope, loadOrder);
    }

    /**
     * @param encoder classification scope
     * @param speech voice conditioning scope
     * @param order model residency policy
     */
    public void configure(final SpeechScope encoder, final SpeechScope speech, final FeatureLoadOrder order) {
        encoderScope = encoder;
        ttsScope = speech;
        loadOrder = order;
        normalizeLoadOrder();
    }

    /** @param model GoEmotions encoder */
    public void setBertModel(final ModelEntry model) {
        bertModel = model;
    }

    /** @param model speech conditioning encoder */
    public void setT5Model(final ModelEntry model) {
        t5Model = model;
    }

    /** @param model speech decoder */
    public void setTtsModel(final ModelEntry model) {
        ttsModel = model;
        normalizeLoadOrder();
    }

    /** Encoders first only applies to the optional T5 conditioning stage. */
    private void normalizeLoadOrder() {
        if (loadOrder == FeatureLoadOrder.ENCODERS_FIRST && ttsModel != null && ttsModel.getPurpose().usesAudioProjector()) {
            loadOrder = FeatureLoadOrder.SEQUENTIAL;
        }
    }

    /**
     * Resolves the registration used to classify emotions.
     *
     * @return selected GoEmotions model, or null
     */
    @JsonIgnore
    public ModelEntry getBertModel() {
        return bertModel;
    }

    /**
     * Resolves the registration that encodes voice descriptions.
     *
     * @return selected text encoder model, or null
     */
    @JsonIgnore
    public ModelEntry getT5Model() {
        return t5Model;
    }

    /**
     * Resolves the registration that generates speech audio.
     *
     * @return selected speech model, or null
     */
    @JsonIgnore
    public ModelEntry getTtsModel() {
        return ttsModel;
    }

    /**
     * Exposes the classifier selection without serializing its model entity.
     *
     * @return selected GoEmotions model ID, or null
     */
    public @Nullable Long getBertModelId() {
        return bertModel == null ? null : bertModel.getId();
    }

    /**
     * Exposes the voice encoder selection to the browser.
     *
     * @return selected text encoder model ID, or null
     */
    public @Nullable Long getT5ModelId() {
        return t5Model == null ? null : t5Model.getId();
    }

    /**
     * Exposes the speech decoder selection to the browser.
     *
     * @return selected speech model ID, or null
     */
    public @Nullable Long getTtsModelId() {
        return ttsModel == null ? null : ttsModel.getId();
    }

    /** @param model Pocket TTS audio projector */
    public void setPocketTtsProjector(final ModelEntry model) {
        pocketTtsProjector = model;
    }

    /** @return selected Pocket TTS audio projector */
    @JsonIgnore
    public ModelEntry getPocketTtsProjector() {
        return pocketTtsProjector;
    }

    /** @return selected Pocket TTS audio projector ID, or null */
    public @Nullable Long getPocketTtsProjectorId() {
        return pocketTtsProjector == null ? null : pocketTtsProjector.getId();
    }

    /** @param model Qwen3-TTS audio projector */
    public void setQwen3TtsProjector(final ModelEntry model) {
        qwen3TtsProjector = model;
    }

    /** @return selected Qwen3-TTS audio projector */
    @JsonIgnore
    public ModelEntry getQwen3TtsProjector() {
        return qwen3TtsProjector;
    }

    /** @return selected Qwen3-TTS audio projector ID, or null */
    public @Nullable Long getQwen3TtsProjectorId() {
        return qwen3TtsProjector == null ? null : qwen3TtsProjector.getId();
    }

    /**
     * Uses one classification per response when the scope is unset.
     *
     * @return scope for GoEmotion
     */
    public SpeechScope getEncoderScope() {
        return encoderScope == null ? SpeechScope.PER_RESPONSE : encoderScope;
    }

    /**
     * Defaults to per-sentence voice conditioning and synthesis.
     *
     * @return scope for speech and optional T5 conditioning
     */
    public SpeechScope getTtsScope() {
        return ttsScope == null ? SpeechScope.PER_SENTENCE : ttsScope;
    }

    /**
     * Uses sequential model loading for assignments without a saved policy.
     *
     * @return model residency policy
     */
    public FeatureLoadOrder getLoadOrder() {
        return loadOrder == null ? FeatureLoadOrder.SEQUENTIAL : loadOrder;
    }

    /**
     * Identifies the registration used to compact the transcript.
     *
     * @return selected summary registration ID
     */
    public @Nullable Long getSummaryModelId() {
        return summaryModel == null ? null : summaryModel.getId();
    }

    /**
     * Resolves the summary model within the owning catalog.
     *
     * @return assigned summary model for ID remapping
     */
    @JsonIgnore
    public ModelEntry getSummaryModel() {
        return summaryModel;
    }

    /**
     * Assigns the summary stage or disables it with a null registration.
     *
     * @param model selected model from the owning catalog
     */
    public void setSummaryModel(final ModelEntry model) {
        summaryModel = model;
    }

    /** @return scene prompt model ID, or null when Draw Scene is off */
    public @Nullable Long getScenePromptModelId() {
        return scenePromptModel == null ? null : scenePromptModel.getId();
    }

    /** @return selected scene prompt model */
    @JsonIgnore
    public ModelEntry getScenePromptModel() {
        return scenePromptModel;
    }

    /** @param model scene prompt model, or null to disable Draw Scene */
    public void setScenePromptModel(final ModelEntry model) {
        scenePromptModel = model;
    }

    /** @return Qwen3-VL image text encoder registration ID, or null when unassigned */
    public @Nullable Long getFluxEncoderId() {
        return fluxEncoder == null ? null : fluxEncoder.getId();
    }

    /** @return the selected Qwen3-VL image text encoder */
    @JsonIgnore
    public ModelEntry getFluxEncoder() {
        return fluxEncoder;
    }

    /** @param model selected Qwen3-VL image text encoder */
    public void setFluxEncoder(final ModelEntry model) {
        fluxEncoder = model;
    }

    /** @return FLUX diffusion transformer registration ID, or null when unassigned */
    public @Nullable Long getFluxModelId() {
        return fluxModel == null ? null : fluxModel.getId();
    }

    /** @return the selected FLUX diffusion transformer */
    @JsonIgnore
    public ModelEntry getFluxModel() {
        return fluxModel;
    }

    /** @param model selected FLUX diffusion transformer */
    public void setFluxModel(final ModelEntry model) {
        fluxModel = model;
    }

    /** @return FLUX autoencoder registration ID, or null when unassigned */
    public @Nullable Long getFluxVaeId() {
        return fluxVae == null ? null : fluxVae.getId();
    }

    /** @return the selected FLUX autoencoder */
    @JsonIgnore
    public ModelEntry getFluxVae() {
        return fluxVae;
    }

    /** @param model selected FLUX autoencoder */
    public void setFluxVae(final ModelEntry model) {
        fluxVae = model;
    }

    /** @return selected CLIP-L text encoder ID */
    public @Nullable Long getFluxClipId() {
        return fluxClip == null ? null : fluxClip.getId();
    }

    /** @return selected CLIP-L text encoder */
    @JsonIgnore
    public ModelEntry getFluxClip() {
        return fluxClip;
    }

    /** @param model selected CLIP-L text encoder */
    public void setFluxClip(final ModelEntry model) {
        fluxClip = model;
    }

    /** @return selected T5-XXL text encoder ID */
    public @Nullable Long getFluxT5Id() {
        return fluxT5 == null ? null : fluxT5.getId();
    }

    /** @return selected T5-XXL text encoder */
    @JsonIgnore
    public ModelEntry getFluxT5() {
        return fluxT5;
    }

    /** @param model selected T5-XXL text encoder */
    public void setFluxT5(final ModelEntry model) {
        fluxT5 = model;
    }

    /** @return selected Mistral Small 3.2 text encoder ID */
    public @Nullable Long getFluxMistralId() {
        return fluxMistral == null ? null : fluxMistral.getId();
    }

    /** @return selected Mistral Small 3.2 text encoder */
    @JsonIgnore
    public ModelEntry getFluxMistral() {
        return fluxMistral;
    }

    /** @param model selected Mistral Small 3.2 text encoder */
    public void setFluxMistral(final ModelEntry model) {
        fluxMistral = model;
    }

    /** @return selected FLUX.2 Klein encoder ID */
    public @Nullable Long getFluxQwenId() {
        return fluxQwen == null ? null : fluxQwen.getId();
    }

    /** @return selected FLUX.2 Klein encoder */
    @JsonIgnore
    public ModelEntry getFluxQwen() {
        return fluxQwen;
    }

    /** @param model selected FLUX.2 Klein encoder */
    public void setFluxQwen(final ModelEntry model) {
        fluxQwen = model;
    }

    /** @return selected FLUX.1 autoencoder ID */
    public @Nullable Long getFlux1VaeId() {
        return flux1Vae == null ? null : flux1Vae.getId();
    }

    /** @return selected FLUX.1 autoencoder */
    @JsonIgnore
    public ModelEntry getFlux1Vae() {
        return flux1Vae;
    }

    /** @param model selected FLUX.1 autoencoder */
    public void setFlux1Vae(final ModelEntry model) {
        flux1Vae = model;
    }

    /** @return selected FLUX prompt upsampler ID */
    public @Nullable Long getFluxPupId() {
        return fluxPup == null ? null : fluxPup.getId();
    }

    /** @return selected FLUX prompt upsampler */
    @JsonIgnore
    public ModelEntry getFluxPup() {
        return fluxPup;
    }

    /** @param model selected FLUX prompt upsampler */
    public void setFluxPup(final ModelEntry model) {
        fluxPup = model;
    }

    /** @return selected FLUX LoRA adapter ID */
    public @Nullable Long getFluxLoraId() {
        return fluxLora == null ? null : fluxLora.getId();
    }

    /** @return selected FLUX LoRA adapter */
    @JsonIgnore
    public ModelEntry getFluxLora() {
        return fluxLora;
    }

    /** @param model selected FLUX LoRA adapter */
    public void setFluxLora(final ModelEntry model) {
        fluxLora = model;
    }
}

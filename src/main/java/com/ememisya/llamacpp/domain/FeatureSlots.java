package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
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

    /** The application uses one shared set of slots. */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "feature_slots_snapshot")
    @SequenceGenerator(name = "feature_slots_snapshot", sequenceName = "feature_slots_snapshot_seq",
            initialValue = 2, allocationSize = 1)
    private Integer id;

    /** Selected GoEmotions encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bert_model_id")
    private ModelEntry bertModel;

    /** Selected text encoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "t5_model_id")
    private ModelEntry t5Model;

    /** Selected Parler decoder. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tts_model_id")
    private ModelEntry ttsModel;

    /** The model used to compact the transcript. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "summary_model_id")
    private ModelEntry summaryModel;

    /** SpeechScope of GoEmotion classification. */
    @Enumerated(EnumType.STRING)
    private SpeechScope encoderScope;

    /** SpeechScope of T5 voice conditioning and Parler synthesis. */
    @Enumerated(EnumType.STRING)
    private SpeechScope ttsScope;

    /** Model residency policy for the speech pipeline. */
    @Enumerated(EnumType.STRING)
    private FeatureLoadOrder loadOrder;

    /** Constructor for JPA. */
    protected FeatureSlots() {
    }

    /**
     * Represents the effective assignments for each feature.
     *
     * @param bertModel selected GoEmotions encoder
     * @param t5Model selected text encoder
     * @param ttsModel selected Parler decoder
     */
    public FeatureSlots(final ModelEntry bertModel, final ModelEntry t5Model, final ModelEntry ttsModel) {
        this(bertModel, t5Model, ttsModel, SpeechScope.PER_RESPONSE, SpeechScope.PER_SENTENCE, FeatureLoadOrder.SEQUENTIAL);
    }

    /**
     * @param bertModel selected GoEmotions encoder
     * @param t5Model selected text encoder
     * @param ttsModel selected Parler decoder
     * @param encoderScope scope of GoEmotion classification
     * @param ttsScope scope of T5 voice conditioning and Parler synthesis
     * @param loadOrder model loading policy
     */
    public FeatureSlots(final ModelEntry bertModel, final ModelEntry t5Model, final ModelEntry ttsModel,
            final SpeechScope encoderScope, final SpeechScope ttsScope, final FeatureLoadOrder loadOrder) {
        this.bertModel = bertModel;
        this.t5Model = t5Model;
        this.ttsModel = ttsModel;
        this.encoderScope = encoderScope;
        this.ttsScope = ttsScope;
        this.loadOrder = loadOrder;
    }

    /** @return selected GoEmotions model, or null */
    @JsonIgnore
    public ModelEntry getBertModel() {
        return bertModel;
    }

    /** @return selected text encoder model, or null */
    @JsonIgnore
    public ModelEntry getT5Model() {
        return t5Model;
    }

    /** @return selected Parler model, or null */
    @JsonIgnore
    public ModelEntry getTtsModel() {
        return ttsModel;
    }

    /** @return selected GoEmotions model ID, or null */
    public @Nullable Long getBertModelId() {
        return bertModel == null ? null : bertModel.getId();
    }

    /** @return selected text encoder model ID, or null */
    public @Nullable Long getT5ModelId() {
        return t5Model == null ? null : t5Model.getId();
    }

    /** @return selected Parler model ID, or null */
    public @Nullable Long getTtsModelId() {
        return ttsModel == null ? null : ttsModel.getId();
    }

    /** @return scope for GoEmotion */
    public SpeechScope getEncoderScope() {
        return encoderScope == null ? SpeechScope.PER_RESPONSE : encoderScope;
    }

    /** @return scope for T5 and Parler */
    public SpeechScope getTtsScope() {
        return ttsScope == null ? SpeechScope.PER_SENTENCE : ttsScope;
    }

    /** @return model residency policy */
    public FeatureLoadOrder getLoadOrder() {
        return loadOrder == null ? FeatureLoadOrder.SEQUENTIAL : loadOrder;
    }

    /** @return selected summary registration ID */
    public @Nullable Long getSummaryModelId() {
        return summaryModel == null ? null : summaryModel.getId();
    }

    /** @return assigned summary model for snapshot remapping */
    @JsonIgnore
    public ModelEntry getSummaryModel() {
        return summaryModel;
    }

    /** @param model selected model from the owning catalog */
    public void setSummaryModel(final ModelEntry model) {
        summaryModel = model;
    }
}

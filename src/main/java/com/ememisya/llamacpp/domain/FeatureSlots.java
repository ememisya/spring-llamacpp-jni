package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** Application-wide model assignments for specialized features. */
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
        this.bertModel = bertModel;
        this.t5Model = t5Model;
        this.ttsModel = ttsModel;
    }

    /** @return identifier of the shared feature slots */
    @JsonIgnore
    public Integer getId() {
        return id;
    }

    /** @param id feature slots identifier */
    public void setId(final Integer id) {
        this.id = id;
    }

    /** @return selected GoEmotions model, or null */
    @JsonIgnore
    public ModelEntry getBertModel() {
        return bertModel;
    }

    /** @param bertModel selected GoEmotions model */
    public void setBertModel(final ModelEntry bertModel) {
        this.bertModel = bertModel;
    }

    /** @return selected text encoder model, or null */
    @JsonIgnore
    public ModelEntry getT5Model() {
        return t5Model;
    }

    /** @param t5Model selected text encoder model */
    public void setT5Model(final ModelEntry t5Model) {
        this.t5Model = t5Model;
    }

    /** @return selected Parler model, or null */
    @JsonIgnore
    public ModelEntry getTtsModel() {
        return ttsModel;
    }

    /** @param ttsModel selected Parler model */
    public void setTtsModel(final ModelEntry ttsModel) {
        this.ttsModel = ttsModel;
    }

    /** @return selected GoEmotions model ID, or null */
    public Long getBertModelId() {
        return bertModel == null ? null : bertModel.getId();
    }

    /** @return selected text encoder model ID, or null */
    public Long getT5ModelId() {
        return t5Model == null ? null : t5Model.getId();
    }

    /** @return selected Parler model ID, or null */
    public Long getTtsModelId() {
        return ttsModel == null ? null : ttsModel.getId();
    }
}

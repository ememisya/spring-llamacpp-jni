package com.ememisya.llamacpp.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** A saved model-switch rule with ordered predicates. */
@Entity
@Table(name = "chat_flow_rule")
public class ChatFlowRule {

    /** Stable identifier across edits and reordering. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Catalog ID of the rule's destination model. */
    @Column(nullable = false)
    private Long targetModelId;

    /** Destination registration in the same catalog or snapshot. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_model_entry_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private ModelEntry targetModel;

    /** Previous-model predicates in the order specified by the user. */
    @ElementCollection
    @CollectionTable(name = "chat_flow_rule_model", joinColumns = @JoinColumn(name = "rule_id"))
    @OrderColumn(name = "condition_order")
    private List<ChatFlowModelCondition> previousModels = new ArrayList<>();

    /** Emotion predicates in the order specified by the user. */
    @ElementCollection
    @CollectionTable(name = "chat_flow_rule_emotion", joinColumns = @JoinColumn(name = "rule_id"))
    @OrderColumn(name = "condition_order")
    private List<ChatFlowEmotionCondition> emotions = new ArrayList<>();

    /** Constructor for JPA. */
    public ChatFlowRule() {
    }

    /** @return stable rule ID */
    public Long getId() {
        return id;
    }

    /** @param id rule identifier */
    public void setId(final Long id) {
        this.id = id;
    }

    /** @return destination chat model ID */
    public Long getTargetModelId() {
        return targetModelId;
    }

    /** @param targetModelId destination chat model ID */
    public void setTargetModelId(final Long targetModelId) {
        this.targetModelId = targetModelId;
    }

    /** @return previous-model predicates in evaluation order */
    public List<ChatFlowModelCondition> getPreviousModels() {
        return previousModels;
    }

    /** @param previousModels replacement previous-model predicates */
    public void setPreviousModels(final List<ChatFlowModelCondition> previousModels) {
        final List<ChatFlowModelCondition> replacement = new ArrayList<>(previousModels);
        this.previousModels.clear();
        this.previousModels.addAll(replacement);
    }

    /** @return emotion predicates in evaluation order */
    public List<ChatFlowEmotionCondition> getEmotions() {
        return emotions;
    }

    /** @param emotions replacement emotion predicates */
    public void setEmotions(final List<ChatFlowEmotionCondition> emotions) {
        final List<ChatFlowEmotionCondition> replacement = new ArrayList<>(emotions);
        this.emotions.clear();
        this.emotions.addAll(replacement);
    }

    /** @return destination registration, if available */
    public ModelEntry getTargetModel() {
        return targetModel;
    }

    /** @param targetModel destination registration */
    public void setTargetModel(final ModelEntry targetModel) {
        this.targetModel = targetModel;
    }
}

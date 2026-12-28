package com.ememisya.llamacpp.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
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

    /** Destination registration in the same catalog or saved state. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_model_entry_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private ModelEntry targetModel;

    /** Previous-model predicates in the order specified by the user. */
    @ManyToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "chat_flow_rule_previous_models", joinColumns = @JoinColumn(name = "rule_id"),
            inverseJoinColumns = @JoinColumn(name = "condition_id"))
    @OrderColumn(name = "condition_order")
    private List<ChatFlowModelCondition> previousModels = new ArrayList<>();

    /** Emotion predicates in the order specified by the user. */
    @ManyToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "chat_flow_rule_emotions", joinColumns = @JoinColumn(name = "rule_id"),
            inverseJoinColumns = @JoinColumn(name = "condition_id"))
    @OrderColumn(name = "condition_order")
    private List<ChatFlowEmotionCondition> emotions = new ArrayList<>();

    /** Constructor for JPA. */
    public ChatFlowRule() {
    }

    /**
     * Identifies a rule independently of its current priority.
     *
     * @return stable rule ID
     */
    public Long getId() {
        return id;
    }

    /**
     * Reads the destination ID retained when the model is deleted.
     *
     * @return destination chat model ID
     */
    public Long getTargetModelId() {
        return targetModelId;
    }

    /**
     * Records the destination ID independently of the model relationship.
     *
     * @param targetModelId destination chat model ID
     */
    public void setTargetModelId(final Long targetModelId) {
        this.targetModelId = targetModelId;
    }

    /**
     * Lists the models that may have generated the previous reply.
     *
     * @return previous-model predicates in evaluation order
     */
    public List<ChatFlowModelCondition> getPreviousModels() {
        return previousModels;
    }

    /**
     * Updates the accepted models while preserving the managed collection.
     *
     * @param previousModels replacement previous-model predicates
     */
    public void setPreviousModels(final List<ChatFlowModelCondition> previousModels) {
        final List<ChatFlowModelCondition> replacement = new ArrayList<>(previousModels);
        this.previousModels.clear();
        this.previousModels.addAll(replacement);
    }

    /**
     * Reads the comparisons that decide whether this rule matches.
     *
     * @return emotion predicates in evaluation order
     */
    public List<ChatFlowEmotionCondition> getEmotions() {
        return emotions;
    }

    /**
     * Replaces the expression in order without detaching its managed list.
     *
     * @param emotions replacement emotion predicates
     */
    public void setEmotions(final List<ChatFlowEmotionCondition> emotions) {
        final List<ChatFlowEmotionCondition> replacement = new ArrayList<>(emotions);
        this.emotions.clear();
        this.emotions.addAll(replacement);
    }

    /**
     * Resolves the destination in the rule's owning catalog.
     *
     * @return destination registration, if available
     */
    public ModelEntry getTargetModel() {
        return targetModel;
    }

    /**
     * Links the rule to a working or saved model.
     *
     * @param targetModel destination registration
     */
    public void setTargetModel(final ModelEntry targetModel) {
        this.targetModel = targetModel;
    }
}

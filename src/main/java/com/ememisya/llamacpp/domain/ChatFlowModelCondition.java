package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.persistence.SharedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** One model accepted by a routing rule. */
@Entity
@Table(name = "chat_flow_model_condition")
@Immutable
public class ChatFlowModelCondition extends SharedEntity {

    /** Original identifier retained if a registration has been removed. */
    @Column(name = "condition_model_id", nullable = false)
    private Long modelId;

    /** Fixed connector stored with each eligible previous model. */
    @Column(name = "join_operator", nullable = false)
    private String join = "OR";

    /** Model belonging to the same catalog or saved state as the rule. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "condition_model_entry_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private ModelEntry model;

    /** Constructor for JPA. */
    protected ChatFlowModelCondition() {
    }

    /**
     * Creates a model condition.
     *
     * @param modelId model identifier used by the rule
     * @param model associated model, if available
     */
    public ChatFlowModelCondition(final Long modelId, final ModelEntry model) {
        this.modelId = modelId;
        this.model = model;
    }

    /**
     * Identifies the previous model even after its registration is removed.
     *
     * @return model identifier used by the rule
     */
    public Long getModelId() {
        return modelId;
    }

    /**
     * Resolves the previous model within the rule's owning catalog.
     *
     * @return associated model
     */
    public ModelEntry getModel() {
        return model;
    }

}

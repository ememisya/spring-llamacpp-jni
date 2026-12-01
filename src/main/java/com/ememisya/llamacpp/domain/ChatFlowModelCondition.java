package com.ememisya.llamacpp.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** One model accepted by a routing rule. */
@Embeddable
public class ChatFlowModelCondition {

    /** Original identifier retained if a registration has been removed. */
    @Column(name = "condition_model_id", nullable = false)
    private Long modelId;

    /** Existing column for the connector in older rules. */
    @Column(name = "join_operator", nullable = false)
    private String join = "OR";

    /** Model belonging to the same catalog or snapshot as the rule. */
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

    /** @return model identifier used by the rule */
    public Long getModelId() {
        return modelId;
    }

    /** @param modelId model identifier used by the rule */
    public void setModelId(final Long modelId) {
        this.modelId = modelId;
    }

    /** @return persisted connector */
    public String getJoin() {
        return join;
    }

    /** @param join persisted connector */
    public void setJoin(final String join) {
        this.join = join;
    }

    /** @return associated model */
    public ModelEntry getModel() {
        return model;
    }

    /** @param model associated model */
    public void setModel(final ModelEntry model) {
        this.model = model;
    }
}

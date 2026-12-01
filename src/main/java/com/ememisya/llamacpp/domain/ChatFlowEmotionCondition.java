package com.ememisya.llamacpp.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** A classifier comparison stored in the ordered conditions of a routing rule. */
@Embeddable
public class ChatFlowEmotionCondition {

    /** Classifier label. */
    @Column(length = 32, nullable = false)
    private String category;

    /** Comparison operator. */
    @Column(name = "comparison", nullable = false)
    private String operator;

    /** Score threshold. */
    @Column(nullable = false)
    private Double threshold;

    /** Connector to the previous comparison. */
    @Column(name = "join_operator", nullable = false)
    private String join;

    /** Constructor for JPA. */
    protected ChatFlowEmotionCondition() {
    }

    /**
     * Creates a classifier comparison.
     *
     * @param category classifier label
     * @param operator comparison operator
     * @param threshold score threshold
     * @param join connector to the previous comparison
     */
    public ChatFlowEmotionCondition(final String category, final String operator, final Double threshold,
            final String join) {
        this.category = category;
        this.operator = operator;
        this.threshold = threshold;
        this.join = join;
    }

    /** @return classifier label */
    public String getCategory() {
        return category;
    }

    /** @param category classifier label */
    public void setCategory(final String category) {
        this.category = category;
    }

    /** @return comparison operator */
    public String getOperator() {
        return operator;
    }

    /** @param operator comparison operator */
    public void setOperator(final String operator) {
        this.operator = operator;
    }

    /** @return score threshold */
    public Double getThreshold() {
        return threshold;
    }

    /** @param threshold score threshold */
    public void setThreshold(final Double threshold) {
        this.threshold = threshold;
    }

    /** @return connector to the previous comparison */
    public String getJoin() {
        return join;
    }

    /** @param join connector to the previous comparison */
    public void setJoin(final String join) {
        this.join = join;
    }
}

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

    /**
     * Identifies the GoEmotions score to compare.
     *
     * @return classifier label
     */
    public String getCategory() {
        return category;
    }

    /**
     * Specifies how the score is compared with the threshold.
     *
     * @return comparison operator
     */
    public String getOperator() {
        return operator;
    }

    /**
     * Reads the percentage used as the comparison boundary.
     *
     * @return score threshold
     */
    public Double getThreshold() {
        return threshold;
    }

    /**
     * Indicates how this comparison combines with the preceding condition.
     *
     * @return connector to the previous comparison
     */
    public String getJoin() {
        return join;
    }

}

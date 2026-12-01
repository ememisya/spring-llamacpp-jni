package com.ememisya.llamacpp.model;

import java.util.List;

/**
 * A rule in the ordered chat flow.
 *
 * @param id existing rule ID, or null for a new rule
 * @param previousModels eligible models that could have generated the reply
 * @param emotions ordered comparisons against GoEmotions scores
 * @param targetModelId chat model to use for the next turn
 */
public record ChatFlowRuleSettings(Long id, List<ChatFlowModelCondition> previousModels,
        List<ChatFlowEmotionCondition> emotions, Long targetModelId) {

    /** Operator connecting a condition to the previous condition in its group. */
    public enum ChatFlowJoin {
        /** Requires both conditions. */
        AND,
        /** Allows either condition. */
        OR
    }

    /** Comparison operators for classifier scores. */
    public enum ChatFlowComparison {
        /** Greater than. */
        GT,
        /** Equal to. */
        EQ,
        /** Less than. */
        LT,
        /** Greater than or equal to. */
        GTE,
        /** Less than or equal to. */
        LTE
    }

    /**
     * Checks which model generated the reply.
     *
     * @param modelId expected chat model ID
     * @param join legacy connector, normalized to OR
     */
    public record ChatFlowModelCondition(
            Long modelId,
            ChatFlowJoin join) {

        /**
         * Retains the existing persistence format while treating model choices as alternatives.
         *
         * @param modelId expected chat model ID
         * @param join connector from an existing rule
         */
        public ChatFlowModelCondition {
            join = ChatFlowJoin.OR;
        }
    }

    /**
     * Tests a single GoEmotions classifier score.
     *
     * @param category GoEmotions label
     * @param operator score comparison
     * @param threshold percentage from zero through one hundred
     * @param join operator connecting to the preceding emotion condition
     */
    public record ChatFlowEmotionCondition(
            String category,
            ChatFlowComparison operator,
            Double threshold,
            ChatFlowJoin join) {
    }
}

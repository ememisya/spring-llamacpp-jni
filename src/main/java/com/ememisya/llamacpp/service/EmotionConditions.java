package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatFlowEmotionCondition;
import com.ememisya.llamacpp.model.ChatFlowEmotionConditionSettings;
import com.ememisya.llamacpp.model.ChatFlowComparison;
import com.ememisya.llamacpp.model.ChatFlowJoin;
import java.util.List;
import java.util.Set;

/** Validates and maps the GoEmotions comparisons shared by both rule editors. */
final class EmotionConditions {

    /** Labels returned by the native GoEmotions classifier. */
    private static final Set<String> CATEGORIES = Set.of(
            "admiration", "amusement", "anger", "annoyance", "approval", "caring", "confusion",
            "curiosity", "desire", "disappointment", "disapproval", "disgust", "embarrassment",
            "excitement", "fear", "gratitude", "grief", "joy", "love", "nervousness", "optimism",
            "pride", "realization", "relief", "remorse", "sadness", "surprise", "neutral");

    /** Keeps the shared persistence mappings stateless. */
    private EmotionConditions() {
    }

    /**
     * Checks the category, comparison, join and percentage of each condition.
     *
     * @param conditions submitted emotion conditions in expression order
     */
    static void validate(final List<ChatFlowEmotionConditionSettings> conditions) {
        if (conditions == null || conditions.isEmpty()) {
            throw new IllegalArgumentException("Each rule needs at least one emotion condition");
        }
        for (final var condition : conditions) {
            if (condition == null || condition.category() == null || !CATEGORIES.contains(condition.category())
                    || condition.operator() == null || condition.join() == null || condition.threshold() == null
                    || !Double.isFinite(condition.threshold())
                    || condition.threshold() < 0 || condition.threshold() > 100) {
                throw new IllegalArgumentException("Use a GoEmotions category and a threshold from 0 to 100");
            }
        }
    }

    /**
     * Stores comparison operators and joins by their enum names.
     *
     * @param conditions validated comparisons
     * @return ordered comparisons for a persistence collection
     */
    static List<ChatFlowEmotionCondition> toEntities(
            final List<ChatFlowEmotionConditionSettings> conditions) {
        return conditions.stream().map(condition -> new ChatFlowEmotionCondition(condition.category(),
                condition.operator().name(), condition.threshold(), condition.join().name())).toList();
    }

    /**
     * Rebuilds the editor's typed comparisons from persisted values.
     *
     * @param conditions persisted comparisons
     * @return ordered comparisons for HTTP
     */
    static List<ChatFlowEmotionConditionSettings> describe(final List<ChatFlowEmotionCondition> conditions) {
        return conditions.stream().map(condition -> new ChatFlowEmotionConditionSettings(
                condition.getCategory(), ChatFlowComparison.valueOf(condition.getOperator()),
                condition.getThreshold(), ChatFlowJoin.valueOf(condition.getJoin()))).toList();
    }
}

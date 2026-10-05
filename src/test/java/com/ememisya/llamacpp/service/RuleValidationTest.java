package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.model.ChatFlowComparison;
import com.ememisya.llamacpp.model.ChatFlowEmotionConditionSettings;
import com.ememisya.llamacpp.model.ChatFlowJoin;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks rule input validation across both GoEmotion consumers. */
class RuleValidationTest {

    /** @return invalid or incomplete emotion comparisons */
    private static Stream<List<ChatFlowEmotionConditionSettings>> malformedConditions() {
        return Stream.of(null, List.of(), Collections.singletonList(null),
                List.of(new ChatFlowEmotionConditionSettings(null, ChatFlowComparison.GT, 50.0, ChatFlowJoin.AND)),
                List.of(new ChatFlowEmotionConditionSettings("other", ChatFlowComparison.GT, 50.0, ChatFlowJoin.AND)),
                List.of(new ChatFlowEmotionConditionSettings("joy", null, 50.0, ChatFlowJoin.AND)),
                List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, 50.0, null)),
                List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, null, ChatFlowJoin.AND)),
                List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, Double.NaN, ChatFlowJoin.AND)),
                List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, -1.0, ChatFlowJoin.AND)),
                List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, 101.0, ChatFlowJoin.AND)));
    }

    /** @param conditions malformed user input */
    @ParameterizedTest
    @MethodSource("malformedConditions")
    void rejectsInvalidEmotionComparisons(final List<ChatFlowEmotionConditionSettings> conditions) {
        assertThrows(IllegalArgumentException.class, () -> EmotionConditions.validate(conditions));
    }

    /** Validates complete flow rule structures and both percentage endpoints. */
    @Test
    void requiresRoutingTargetsAndPreviousModelIds() {
        final var scores = List.of(
                new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GTE, 0.0, ChatFlowJoin.AND),
                new ChatFlowEmotionConditionSettings("fear", ChatFlowComparison.LTE, 100.0, ChatFlowJoin.OR));
        assertThrows(IllegalArgumentException.class, () -> ChatFlowService.validateRule(null));
        assertThrows(IllegalArgumentException.class,
                () -> ChatFlowService.validateRule(new ChatFlowRuleSettings(null, List.of(), scores, null)));
        assertThrows(IllegalArgumentException.class,
                () -> ChatFlowService.validateRule(new ChatFlowRuleSettings(null, null, scores, 7L)));
        assertThrows(IllegalArgumentException.class, () -> ChatFlowService.validateRule(
                new ChatFlowRuleSettings(null, Collections.singletonList(null), scores, 7L)));
        assertThrows(IllegalArgumentException.class, () -> ChatFlowService.validateRule(
                new ChatFlowRuleSettings(null, java.util.Collections.singletonList(null), scores, 7L)));
        assertDoesNotThrow(() -> ChatFlowService.validateRule(new ChatFlowRuleSettings(null, List.of(), scores, 7L)));
    }
}

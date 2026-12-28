package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.session.WorkspaceTest;
import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatFlowRule;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.repository.ChatFlowRepository;
import com.ememisya.llamacpp.model.ChatFlowComparison;
import com.ememisya.llamacpp.model.ChatFlowEmotionConditionSettings;
import com.ememisya.llamacpp.model.ChatFlowJoin;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Checks rule input validation across both GoEmotion consumers. */
class RuleValidationTest extends WorkspaceTest {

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
        assertDoesNotThrow(() -> ChatFlowService.validateRule(new ChatFlowRuleSettings(null, List.of(), scores, 7L)));
    }

    /** An edit can preserve a deleted target, but cannot introduce another missing target. */
    @Test
    void allowsOnlyTheOriginalMissingTarget() {
        final var repository = mock(ChatFlowRepository.class);
        final var service = new ChatFlowService(repository, mock(ModelCatalogService.class));
        final var flow = new ChatFlow();
        final var rule = new ChatFlowRule();
        ReflectionTestUtils.setField(rule, "id", 42L);
        rule.setTargetModelId(7L);
        flow.setRules(List.of(rule));
        when(repository.findByWorkspace("tester")).thenReturn(Optional.of(flow));

        final var scores = List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, 50.0,
                ChatFlowJoin.AND));
        final var edit = new ChatFlowRuleSettings(42L, List.of(), scores, 7L);
        assertEquals(List.of(edit), service.patch(current -> List.of(edit)));
        final var invalid = new ChatFlowRuleSettings(42L, List.of(), scores, 8L);
        assertThrows(IllegalArgumentException.class, () -> service.patch(current -> List.of(invalid)));
        assertEquals(List.of(edit), service.list());
    }
}

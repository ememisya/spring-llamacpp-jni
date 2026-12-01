package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatFlowRule;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelEntry.Purpose;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowEmotionCondition;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowModelCondition;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowComparison;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowJoin;
import com.ememisya.llamacpp.repository.ChatFlowRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Reads and writes chat flow rules as an ordered unit. */
@Service
public class ChatFlowService {

    /** Labels returned by the native GoEmotions classifier. */
    private static final Set<String> EMOTION_CATEGORIES = Set.of(
            "admiration", "amusement", "anger", "annoyance", "approval", "caring", "confusion",
            "curiosity", "desire", "disappointment", "disapproval", "disgust", "embarrassment",
            "excitement", "fear", "gratitude", "grief", "joy", "love", "nervousness", "optimism",
            "pride", "realization", "relief", "remorse", "sadness", "surprise", "neutral");

    /** Saved chat flow. */
    private final ChatFlowRepository flows;

    /** Catalog of available chat models. */
    private final ModelCatalogService catalog;

    /**
     * Creates the chat flow service.
     *
     * @param flows flow repository
     * @param catalog model catalog
     */
    public ChatFlowService(final ChatFlowRepository flows, final ModelCatalogService catalog) {
        this.flows = flows;
        this.catalog = catalog;
    }

    /** @return rules in priority order */
    @Transactional(readOnly = true)
    public List<ChatFlowRuleSettings> list() {
        return flows.findById(1).map(ChatFlow::getRules)
                .orElse(List.of()).stream().map(ChatFlowService::describe).toList();
    }

    /**
     * Applies the edited list in one transaction, preserving identifiers and the supplied order.
     *
     * @param settings edited rules
     * @return saved rules in priority order
     */
    @Transactional
    public List<ChatFlowRuleSettings> save(final List<ChatFlowRuleSettings> settings) {
        flows.lockForUpdate();
        final ChatFlow flow = flows.findById(1).orElseThrow();
        final Map<Long, ChatFlowRule> existing = new HashMap<>();
        for (final ChatFlowRule rule : flow.getRules()) {
            existing.put(rule.getId(), rule);
        }
        final Map<Long, ModelEntry> models = new HashMap<>();
        catalog.list().stream().filter(model -> model.getPurpose() == Purpose.CHAT)
                .forEach(model -> models.put(model.getId(), model));
        final List<ChatFlowRule> ordered = new ArrayList<>();
        for (final ChatFlowRuleSettings rule : settings) {
            validateRule(rule);
            final ChatFlowRule original = rule.id() == null ? null : existing.remove(rule.id());
            if (rule.id() != null && original == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The saved rules changed. Reopen Chat Flow and try again.");
            }
            validateModels(rule, original == null ? null : describe(original), models.keySet());
            final ChatFlowRule entity = original == null ? new ChatFlowRule() : original;
            configure(entity, rule, models);
            ordered.add(entity);
        }
        flow.setRules(ordered);
        flows.flush();
        return flow.getRules().stream().map(ChatFlowService::describe).toList();
    }

    /**
     * Replaces the working rules with copies whose references already use working model IDs.
     *
     * @param rules ordered restored rules
     * @param models working registrations indexed by ID
     */
    void restore(final List<ChatFlowRuleSettings> rules, final Map<Long, ModelEntry> models) {
        flows.lockForUpdate();
        final ChatFlow flow = flows.findById(1).orElseThrow();
        flow.setRules(rules.stream().map(rule -> copyRule(rule, models)).toList());
    }

    /**
     * Copies a rule into another catalog while keeping its predicates and order.
     *
     * @param rule source rule
     * @param models destination registrations keyed by the rule's model identifiers
     * @return independent rule
     */
    static ChatFlowRule copyRule(final ChatFlowRuleSettings rule, final Map<Long, ModelEntry> models) {
        final ChatFlowRule copy = new ChatFlowRule();
        configure(copy, rule, models);
        return copy;
    }

    /**
     * Updates an entity from validated request values.
     *
     * @param entity rule to update
     * @param rule values to copy
     * @param models registrations referenced by the rule
     */
    private static void configure(final ChatFlowRule entity, final ChatFlowRuleSettings rule,
            final Map<Long, ModelEntry> models) {
        entity.setTargetModelId(rule.targetModelId());
        entity.setTargetModel(models.get(rule.targetModelId()));
        entity.setPreviousModels(rule.previousModels().stream().map(condition ->
                new com.ememisya.llamacpp.domain.ChatFlowModelCondition(condition.modelId(),
                        models.get(condition.modelId()))).toList());
        entity.setEmotions(rule.emotions().stream().map(condition ->
                new com.ememisya.llamacpp.domain.ChatFlowEmotionCondition(condition.category(),
                        condition.operator().name(), condition.threshold(), condition.join().name())).toList());
    }

    /** @param rule persisted rule
     * @return HTTP representation of the rule */
    static ChatFlowRuleSettings describe(final ChatFlowRule rule) {
        final List<ChatFlowModelCondition> previous = rule.getPreviousModels().stream()
                .map(condition -> new ChatFlowModelCondition(
                        modelId(condition.getModel(), condition.getModelId()), ChatFlowJoin.OR)).toList();
        final List<ChatFlowEmotionCondition> emotions = rule.getEmotions().stream()
                .map(condition -> new ChatFlowEmotionCondition(condition.getCategory(),
                        ChatFlowComparison.valueOf(condition.getOperator()), condition.getThreshold(),
                        ChatFlowJoin.valueOf(condition.getJoin()))).toList();
        return new ChatFlowRuleSettings(rule.getId(), previous, emotions,
                modelId(rule.getTargetModel(), rule.getTargetModelId()));
    }

    /** @param model related registration, if still available
     * @param formerId identifier retained for a missing registration
     * @return catalog identifier represented by the relationship */
    private static Long modelId(final ModelEntry model, final Long formerId) {
        if (model == null) {
            return formerId;
        }
        return model.getSnapshotState() == null ? model.getId() : model.getSourceModelId();
    }

    /**
     * Validates the structure of a rule independently of its catalog references.
     *
     * @param rule submitted rule
     */
    static void validateRule(final ChatFlowRuleSettings rule) {
        if (rule == null) {
            throw new IllegalArgumentException("Each chat flow rule must have settings");
        }
        if (rule.targetModelId() == null) {
            throw new IllegalArgumentException("Select a destination chat model for each rule");
        }
        if (rule.previousModels() == null || rule.emotions() == null || rule.emotions().isEmpty()) {
            throw new IllegalArgumentException("Each rule needs at least one emotion condition");
        }
        for (final ChatFlowModelCondition condition : rule.previousModels()) {
            if (condition == null || condition.modelId() == null) {
                throw new IllegalArgumentException("Select a chat model for each previous-model condition");
            }
        }
        for (final ChatFlowEmotionCondition condition : rule.emotions()) {
            if (condition == null || condition.category() == null || !EMOTION_CATEGORIES.contains(condition.category())
                    || condition.operator() == null || condition.join() == null || condition.threshold() == null
                    || !Double.isFinite(condition.threshold())
                    || condition.threshold() < 0 || condition.threshold() > 100) {
                throw new IllegalArgumentException("Use a GoEmotions category and a threshold from 0 to 100");
            }
        }
    }

    /**
     * Checks live catalog references while accepting existing references to removed models.
     *
     * @param rule submitted rule
     * @param original previous rule, if present
     * @param chatModelIds currently registered chat models
     */
    private void validateModels(final ChatFlowRuleSettings rule, final ChatFlowRuleSettings original,
            final Set<Long> chatModelIds) {
        if (!chatModelIds.contains(rule.targetModelId())
                && (original == null || !rule.targetModelId().equals(original.targetModelId()))) {
            throw new IllegalArgumentException("Select a destination chat model for each rule");
        }
        final Set<Long> previousIds = new HashSet<>(chatModelIds);
        if (original != null) {
            original.previousModels().forEach(condition -> previousIds.add(condition.modelId()));
        }
        for (final ChatFlowModelCondition condition : rule.previousModels()) {
            if (!previousIds.contains(condition.modelId())) {
                throw new IllegalArgumentException("Select a chat model for each previous-model condition");
            }
        }
    }
}

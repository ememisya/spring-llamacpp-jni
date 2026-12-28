package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatFlowRule;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.repository.ChatFlowRepository;
import com.ememisya.llamacpp.session.Workspace;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads and writes chat flow rules as an ordered unit. */
@Service
public class ChatFlowService {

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

    /**
     * Reads the working flow in first-match order.
     *
     * @return rules in priority order
     */
    @Transactional(readOnly = true)
    public List<ChatFlowRuleSettings> list() {
        return flows.findByWorkspace(Workspace.key()).map(ChatFlow::getRules)
                .orElse(List.of()).stream().map(ChatFlowService::describe).toList();
    }

    /**
     * Applies the edited list in one transaction, preserving identifiers and the supplied order.
     *
     * @param settings edited rules
     * @return saved rules in priority order
     */
    private List<ChatFlowRuleSettings> save(final List<ChatFlowRuleSettings> settings) {
        final ChatFlow flow = flows.findByWorkspace(Workspace.key()).orElseThrow();
        final Map<Long, ChatFlowRule> existing = new HashMap<>();
        for (final ChatFlowRule rule : flow.getRules()) {
            existing.put(rule.getId(), rule);
        }
        final Map<Long, ModelEntry> models = chatModels();
        final List<ChatFlowRule> ordered = new ArrayList<>();
        for (final ChatFlowRuleSettings rule : settings) {
            validateRule(rule);
            final ChatFlowRule original = existing.get(rule.id());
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
     * Indexes the live registrations that may be selected as routing targets.
     *
     * @return chat models keyed by catalog ID
     */
    private Map<Long, ModelEntry> chatModels() {
        final Map<Long, ModelEntry> models = new HashMap<>();
        catalog.list().stream().filter(model -> model.getPurpose() == ModelPurpose.CHAT)
                .forEach(model -> models.put(model.getId(), model));
        return models;
    }

    /**
     * Locks the working rule list for the entire read, patch and save operation.
     *
     * @param patch changes to the ordered routing rules
     * @return updated rules
     */
    @Transactional
    public List<ChatFlowRuleSettings> patch(final UnaryOperator<List<ChatFlowRuleSettings>> patch) {
        flows.lockForUpdate(Workspace.key());
        final List<ChatFlowRuleSettings> current = list();
        final List<ChatFlowRuleSettings> updated = patch.apply(current);
        return updated == current ? current : save(updated);
    }

    /**
     * Replaces the working rules with copies whose references already use working model IDs.
     *
     * @param rules ordered restored rules
     * @param models working registrations indexed by ID
     */
    void restore(final List<ChatFlowRuleSettings> rules, final Map<Long, ModelEntry> models) {
        flows.lockForUpdate(Workspace.key());
        final ChatFlow flow = flows.findByWorkspace(Workspace.key()).orElseThrow();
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
        entity.setPreviousModels(rule.previousModels().stream().map(id ->
                new com.ememisya.llamacpp.domain.ChatFlowModelCondition(id, models.get(id))).toList());
        entity.setEmotions(EmotionConditions.toEntities(rule.emotions()));
    }

    /**
     * Converts persisted conditions to the editor's ordered rule format.
     *
     * @param rule persisted rule
     * @return HTTP representation of the rule
     */
    static ChatFlowRuleSettings describe(final ChatFlowRule rule) {
        final List<Long> previous = rule.getPreviousModels().stream()
                .map(condition -> modelId(condition.getModel(), condition.getModelId())).toList();
        return new ChatFlowRuleSettings(rule.getId(), previous, EmotionConditions.describe(rule.getEmotions()),
                modelId(rule.getTargetModel(), rule.getTargetModelId()));
    }

    /**
     * Resolves live, saved and deleted registrations to their original catalog IDs.
     *
     * @param model related registration, if still available
     * @param formerId identifier retained for a missing registration
     * @return catalog identifier represented by the relationship
     */
    private static Long modelId(final ModelEntry model, final Long formerId) {
        if (model == null) {
            return formerId;
        }
        return model.getSavedState() == null ? model.getId() : model.getSourceModelId();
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
        EmotionConditions.validate(rule.emotions());
        if (rule.previousModels() == null) {
            throw new IllegalArgumentException("Supply the previous-model list for each rule");
        }
        if (rule.previousModels().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Select a chat model for each previous-model condition");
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
            previousIds.addAll(original.previousModels());
        }
        for (final Long id : rule.previousModels()) {
            if (!previousIds.contains(id)) {
                throw new IllegalArgumentException("Select a chat model for each previous-model condition");
            }
        }
    }
}

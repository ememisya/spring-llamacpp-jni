package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelEntry.Purpose;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowModelCondition;
import com.ememisya.llamacpp.model.ChatStateConfiguration;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import com.ememisya.llamacpp.model.ChatStateView;
import com.ememisya.llamacpp.model.ChatStateView.ChatParamsView;
import com.ememisya.llamacpp.model.ChatStateView.ModelRegistration;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.repository.ChatStateRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Saves and restores independently owned graphs of application entities. */
@Service
public class ChatStateService {

    /** Saved conversations and their entity graphs. */
    private final ChatStateRepository states;

    /** Storage for model copies that belong to a snapshot. */
    private final ModelEntryRepository modelEntries;

    /** Working model catalog. */
    private final ModelCatalogService catalog;

    /** Working chat flow. */
    private final ChatFlowService chatFlow;

    /**
     * Creates the saved state service.
     *
     * @param states saved states
     * @param modelEntries model registrations
     * @param catalog working model catalog
     * @param chatFlow working chat flow
     */
    public ChatStateService(final ChatStateRepository states, final ModelEntryRepository modelEntries,
            final ModelCatalogService catalog, final ChatFlowService chatFlow) {
        this.states = states;
        this.modelEntries = modelEntries;
        this.catalog = catalog;
        this.chatFlow = chatFlow;
    }

    /**
     * Reads a saved state without changing the working configuration.
     *
     * @param id saved state ID
     * @return saved state
     */
    @Transactional(readOnly = true)
    public ChatStateView get(final Long id) {
        final ChatState state = requireState(id);
        return describe(state, savedModels(state), activeSourceId(state), savedConfiguration(state));
    }

    /** @param year selected year
     * @return identifiers of states saved that year */
    public List<ChatStateIdentifier> identifiers(final int year) {
        return states.findByYear(year);
    }

    /** @param id state to delete */
    @Transactional
    public void delete(final Long id) {
        final ChatState state = requireState(id);
        state.setActiveModel(null);
        state.setFeatureSlots(null);
        state.setChatFlow(null);
        states.flush();
        states.delete(state);
    }

    /**
     * Saves a complete and independent copy of the current application state.
     *
     * @param request active profile, transcript, and any working overrides
     * @return new snapshot
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ChatStateView save(final SaveChatStateRequest request) {
        if (request.chatParams() == null) {
            throw new IllegalArgumentException("Chat settings are required");
        }
        final ChatParams active = new ChatParams(request.chatParams());
        final Long activeId = request.modelEntryId();
        final List<ModelEntry> workingModels = catalog.list();
        if (activeId != null && workingModels.stream().noneMatch(model -> activeId.equals(model.getId()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Model entry not found");
        }
        final ChatState state = new ChatState(LocalDateTime.now(), activeId == null ? active : null);
        copyTranscript(request.messages(), active, state);
        states.saveAndFlush(state);

        final Map<Long, ChatParams> overrides = request.modelChatParams() == null
                ? Map.of() : request.modelChatParams();
        final Map<Long, ModelEntry> copies = new LinkedHashMap<>();
        for (final ModelEntry model : workingModels) {
            final Long id = model.getId();
            final ChatParams profile = activeId != null && activeId.equals(id) ? active
                    : overrides.getOrDefault(id, model.getDefaultChatParams());
            final ModelEntry copy = new ModelEntry(model.getLabel(), model.getPath(), model.getGpuLayers(),
                    model.getPurpose());
            copy.setSourceModelId(id);
            copy.setCatalogOrder(copies.size());
            copy.setDefaultChatParams(new ChatParams(profile == null ? catalog.builtInChatParams(model) : profile));
            state.addModelEntry(copy);
            copies.put(id, modelEntries.save(copy));
        }

        final ChatStateConfiguration configuration = resolveConfiguration(request.configuration());
        final FeatureSlotsRequest slots = configuration.featureSlots();
        state.setFeatureSlots(new FeatureSlots(findModel(copies, slots.bertModelId()),
                findModel(copies, slots.t5ModelId()), findModel(copies, slots.ttsModelId())));
        final ChatFlow flow = new ChatFlow();
        flow.setRules(configuration.chatFlow().stream().map(rule -> ChatFlowService.copyRule(rule, copies)).toList());
        state.setChatFlow(flow);
        state.setActiveModel(findModel(copies, activeId));
        states.flush();
        return describe(state, copies, activeId, savedConfiguration(state));
    }

    /**
     * Replaces the working configuration with copies from the selected snapshot.
     *
     * @param id saved state ID
     * @return transcript and restored working configuration
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public ChatStateView restore(final Long id) {
        final ChatState state = requireState(id);
        final Map<Long, ModelEntry> saved = savedModels(state);
        if (state.getFeatureSlots() == null || state.getChatFlow() == null) {
            return describe(state, saved, activeSourceId(state), savedConfiguration(state));
        }

        final Map<Long, ModelEntry> working = new LinkedHashMap<>();
        final Map<Long, Long> restoredIds = new LinkedHashMap<>();
        final List<ModelEntry> before = catalog.list();
        for (final Map.Entry<Long, ModelEntry> item : saved.entrySet()) {
            final ModelEntry copy = item.getValue();
            final Long originalId = item.getKey();
            final Long retainedId = before.stream().filter(model -> originalId.equals(model.getId()))
                    .map(ModelEntry::getId).findFirst()
                    .or(() -> before.stream().filter(model -> originalId.equals(model.getSourceModelId())
                            && !saved.containsKey(model.getId()) && !working.containsKey(model.getId()))
                            .map(ModelEntry::getId).findFirst()).orElse(null);
            final ModelEntry restored = catalog.save(retainedId, new ModelEntryRequest(
                    copy.getLabel(), copy.getPath(), copy.getGpuLayers(), copy.getPurpose()));
            if (retainedId == null) {
                restored.setSourceModelId(originalId);
            }
            restored.setCatalogOrder(working.size());
            catalog.saveDefaults(restored.getId(), new ChatParams(copy.getDefaultChatParams()));
            restoredIds.put(originalId, restored.getId());
            working.put(restored.getId(), restored);
        }

        final ChatStateConfiguration savedSettings = savedConfiguration(state);
        final FeatureSlotsRequest slots = savedSettings.featureSlots();
        final FeatureSlotsRequest restoredSlots = new FeatureSlotsRequest(findId(restoredIds, slots.bertModelId()),
                findId(restoredIds, slots.t5ModelId()), findId(restoredIds, slots.ttsModelId()));
        catalog.saveFeatureSlots(restoredSlots);
        chatFlow.restore(savedSettings.chatFlow().stream().map(rule -> remapRule(rule, restoredIds)).toList(),
                working);
        states.flush();
        for (final ModelEntry old : before) {
            if (!working.containsKey(old.getId())) {
                catalog.delete(old.getId());
            }
        }
        final Long activeId = findId(restoredIds, activeSourceId(state));
        final Long selectedId = activeId != null ? activeId : working.values().stream()
                .filter(model -> model.getPurpose() == Purpose.CHAT).findFirst().map(ModelEntry::getId).orElse(null);
        return describe(state, working, selectedId, new ChatStateConfiguration(restoredSlots, chatFlow.list()));
    }

    /**
     * Looks up a state or reports a missing resource.
     *
     * @param id state ID
     * @return managed state
     */
    private ChatState requireState(final Long id) {
        return states.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "State not found"));
    }

    /**
     * Copies the ordered transcript and recovers a prompt supplied by older clients.
     *
     * @param messages incoming transcript
     * @param active active profile
     * @param state destination state
     */
    private static void copyTranscript(final List<ChatMessage> messages, final ChatParams active, final ChatState state) {
        if (messages == null) {
            return;
        }
        for (final ChatMessage message : messages) {
            if (message == null || message.getRole() == null || message.getContent() == null) {
                throw new IllegalArgumentException("Each chat message needs a role and content");
            }
            state.getMessages().add(new ChatMessage(message));
            if (message.getRole() == ChatMessageRole.SYSTEM && active.getSystemMessage() == null) {
                active.setSystemMessage(message.getContent());
            }
        }
    }

    /**
     * Resolves effective feature configuration at the time of the save.
     *
     * @param working optional request overrides
     * @return effective assignments and rules
     */
    private ChatStateConfiguration resolveConfiguration(final ChatStateConfiguration working) {
        FeatureSlotsRequest slots = working == null ? null : working.featureSlots();
        if (slots == null) {
            final FeatureSlots live = catalog.getFeatureSlots();
            slots = new FeatureSlotsRequest(live.getBertModelId(), live.getT5ModelId(), live.getTtsModelId());
        }
        final List<ChatFlowRuleSettings> rules = working == null || working.chatFlow() == null
                ? chatFlow.list() : working.chatFlow();
        rules.forEach(ChatFlowService::validateRule);
        return new ChatStateConfiguration(slots, rules);
    }

    /** @param state saved snapshot
     * @return registrations indexed by the IDs in use when the state was saved */
    private static Map<Long, ModelEntry> savedModels(final ChatState state) {
        final Map<Long, ModelEntry> models = new LinkedHashMap<>();
        state.getModelEntries().stream().sorted(Comparator.comparing(ModelEntry::getCatalogOrder,
                Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(ModelEntry::getSourceModelId))
                .forEach(model -> models.put(model.getSourceModelId(), model));
        return models;
    }

    /** @param state saved snapshot
     * @return active registration's original ID */
    private static Long activeSourceId(final ChatState state) {
        return state.getActiveModel() == null ? null : state.getActiveModel().getSourceModelId();
    }

    /** @param state saved state
     * @return configuration projected from its relationships */
    private static ChatStateConfiguration savedConfiguration(final ChatState state) {
        final FeatureSlots slots = state.getFeatureSlots();
        if (slots == null || state.getChatFlow() == null) {
            return null;
        }
        return new ChatStateConfiguration(new FeatureSlotsRequest(sourceId(slots.getBertModel()),
                sourceId(slots.getT5Model()), sourceId(slots.getTtsModel())),
                state.getChatFlow().getRules().stream().map(ChatFlowService::describe).toList());
    }

    /**
     * Creates the HTTP representation of a saved snapshot or restored catalog.
     *
     * @param state source transcript
     * @param models registrations indexed by the IDs to expose in the response
     * @param activeId selected registration ID
     * @param configuration effective slots and rules
     * @return HTTP state data
     */
    private static ChatStateView describe(final ChatState state, final Map<Long, ModelEntry> models,
            final Long activeId, final ChatStateConfiguration configuration) {
        final Map<Long, ChatParamsView> profiles = new LinkedHashMap<>();
        if (configuration == null) {
            for (final ChatParams profile : state.getLegacyModelChatParams()) {
                final Long modelId = profile.getModelEntryId();
                if (modelId != null) {
                    profiles.put(modelId, describeProfile(profile, modelId));
                }
            }
        }
        final List<ModelRegistration> registrations = models.entrySet().stream().map(item -> {
            final ModelEntry model = item.getValue();
            profiles.put(item.getKey(), describeProfile(model.getDefaultChatParams(), item.getKey()));
            return new ModelRegistration(item.getKey(), model.getLabel(), model.getPath(), model.getGpuLayers(),
                    model.getPurpose().name());
        }).toList();
        final ChatParams unassigned = state.getUnassignedChatParams();
        final ChatParamsView active = activeId == null
                ? describeProfile(unassigned == null ? new ChatParams() : unassigned,
                        unassigned == null ? null : unassigned.getModelEntryId())
                : profiles.get(activeId);
        return new ChatStateView(state.getId(), state.getTimestamp(), activeId, active, profiles,
                registrations, configuration, state.getMessages());
    }

    /** @param source profile to serialize
     * @param modelId registration identifier used in the response
     * @return detached profile with the response's registration ID */
    private static ChatParamsView describeProfile(final ChatParams source, final Long modelId) {
        final ChatParams profile = new ChatParams(source);
        profile.setId(source.getId());
        if (profile.getScratchPad() == null) {
            profile.setScratchPad("");
        }
        return new ChatParamsView(profile, modelId);
    }

    /** @param rule saved rule
     * @param restoredIds IDs in the restored catalog
     * @return rule referencing the working catalog */
    private static ChatFlowRuleSettings remapRule(final ChatFlowRuleSettings rule, final Map<Long, Long> restoredIds) {
        final List<ChatFlowModelCondition> previous = rule.previousModels().stream()
                .map(condition -> new ChatFlowModelCondition(
                        restoredIds.getOrDefault(condition.modelId(), condition.modelId()), condition.join()))
                .toList();
        return new ChatFlowRuleSettings(null, previous, rule.emotions(),
                restoredIds.getOrDefault(rule.targetModelId(), rule.targetModelId()));
    }

    /** @param model snapshot model
     * @return original catalog ID */
    private static Long sourceId(final ModelEntry model) {
        return model == null ? null : model.getSourceModelId();
    }

    /** @param models registrations by ID
     * @param id lookup ID
     * @return referenced model or null */
    private static ModelEntry findModel(final Map<Long, ModelEntry> models, final Long id) {
        return id == null ? null : models.get(id);
    }

    /** @param ids remapped IDs
     * @param id original ID
     * @return corresponding working ID or null */
    private static Long findId(final Map<Long, Long> ids, final Long id) {
        return id == null ? null : ids.get(id);
    }
}

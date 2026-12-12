package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.ChatSummary;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.TtsDescriptionRule;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.model.ChatStateConfiguration;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import com.ememisya.llamacpp.model.ChatStateView;
import com.ememisya.llamacpp.model.ChatSummaryGroup;
import com.ememisya.llamacpp.model.ModelRegistration;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.repository.ChatStateRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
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
     * @param request active profile and transcript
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
        copyTranscript(request.messages(), state);
        copySummaries(request.summaries(), state);
        states.saveAndFlush(state);

        final Map<Long, ModelEntry> registrations = new LinkedHashMap<>();
        final Map<Long, ModelEntry> copies = new LinkedHashMap<>();
        for (final ModelEntry model : workingModels) {
            final Long id = model.getId();
            registrations.put(id, model);
            final ChatParams profile = activeId != null && activeId.equals(id) ? active
                    : model.getDefaultChatParams();
            final ModelEntry copy = new ModelEntry(model.getLabel(), model.getPath(), model.getGpuLayers(),
                    model.getPurpose());
            copy.setSourceModelId(id);
            copy.setCatalogOrder(copies.size());
            copy.setDefaultChatParams(new ChatParams(profile == null ? catalog.builtInChatParams(model) : profile));
            copy.copyModelParams(model);
            copy.setTtsDescriptionRules(model.getTtsDescriptionRules().stream().map(TtsDescriptionRule::new).toList());
            state.addModelEntry(copy);
            copies.put(id, modelEntries.save(copy));
        }

        final FeatureSlots slots = catalog.getFeatureSlots();
        final FeatureSlots savedSlots = new FeatureSlots(findModel(copies, slots.getBertModelId()),
                findModel(copies, slots.getT5ModelId()), findModel(copies, slots.getTtsModelId()),
                slots.getEncoderScope(), slots.getTtsScope(), slots.getLoadOrder());
        savedSlots.setSummaryModel(findModel(copies, slots.getSummaryModelId()));
        state.setFeatureSlots(savedSlots);
        final ChatFlow flow = new ChatFlow();
        flow.setRules(chatFlow.list().stream().map(rule -> ChatFlowService.copyRule(rule, copies)).toList());
        state.setChatFlow(flow);
        state.setActiveModel(findModel(copies, activeId));
        states.flush();
        return describe(state, copies, registrations, activeId, savedConfiguration(state));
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
            restored.setTtsDescriptionRules(copy.getTtsDescriptionRules().stream().map(TtsDescriptionRule::new).toList());
            catalog.saveDefaults(restored.getId(), new ChatParams(copy.getDefaultChatParams()));
            restored.copyModelParams(copy);
            restoredIds.put(originalId, restored.getId());
            working.put(restored.getId(), restored);
        }

        final ChatStateConfiguration savedSettings = savedConfiguration(state);
        final FeatureSlotsRequest slots = savedSettings.featureSlots();
        final FeatureSlotsRequest restoredSlots = new FeatureSlotsRequest(findId(restoredIds, slots.bertModelId()),
                findId(restoredIds, slots.t5ModelId()), findId(restoredIds, slots.ttsModelId()),
                slots.encoderScope(), slots.ttsScope(), slots.loadOrder(),
                findId(restoredIds, slots.summaryModelId()));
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
                .filter(model -> model.getPurpose() == ModelPurpose.CHAT).findFirst().map(ModelEntry::getId).orElse(null);
        return describe(state, working, working, selectedId, new ChatStateConfiguration(restoredSlots, chatFlow.list()));
    }

    /**
     * Looks up a state or reports a missing resource.
     *
     * @param id state ID
     * @return managed state
     */
    private ChatState requireState(final Long id) {
        return states.findById(id)
                .filter(state -> state.getFeatureSlots() != null && state.getChatFlow() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "State not found"));
    }

    /**
     * Copies the ordered transcript into the snapshot.
     *
     * @param messages incoming transcript
     * @param state destination state
     */
    private static void copyTranscript(final List<ChatMessage> messages, final ChatState state) {
        if (messages == null) {
            return;
        }
        for (final ChatMessage message : messages) {
            if (message == null || message.getRole() == null || message.getContent() == null) {
                throw new IllegalArgumentException("Each chat message needs a role and content");
            }
            state.getMessages().add(new ChatMessage(message));
        }
    }

    /** @param summaries incoming groups
     * @param state snapshot with its copied transcript */
    private static void copySummaries(final List<ChatSummaryGroup> summaries, final ChatState state) {
        if (summaries == null) {
            return;
        }
        final var assigned = new HashSet<Integer>();
        final var messages = state.getMessages();
        for (final ChatSummaryGroup summary : summaries) {
            if (summary == null || summary.content() == null || summary.content().isBlank()
                    || summary.messageIndexes() == null) {
                throw new IllegalArgumentException("Each summary needs text and a list of its messages");
            }
            final var originals = summary.messageIndexes().stream().map(index -> {
                if (index == null || index < 0 || index >= messages.size() || !assigned.add(index)
                        || messages.get(index).getRole() == ChatMessageRole.SYSTEM) {
                    throw new IllegalArgumentException("A summary must refer to distinct conversation messages");
                }
                return messages.get(index);
            }).toList();
            state.getSummaries().add(new ChatSummary(summary.content(), originals));
        }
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
        return new ChatStateConfiguration(new FeatureSlotsRequest(sourceId(slots.getBertModel()),
                sourceId(slots.getT5Model()), sourceId(slots.getTtsModel()),
                slots.getEncoderScope(), slots.getTtsScope(), slots.getLoadOrder(),
                sourceId(slots.getSummaryModel())),
                state.getChatFlow().getRules().stream().map(ChatFlowService::describe).toList());
    }

    /**
     * Creates the HTTP representation of a saved snapshot or restored catalog.
     *
     * @param state source transcript
     * @param models models supplying profile and rule values, keyed by their working catalog ID
     * @param working working registrations used as model references in the response
     * @param activeId selected registration ID
     * @param configuration effective slots and rules
     * @return HTTP state data
     */
    private static ChatStateView describe(final ChatState state, final Map<Long, ModelEntry> models,
            final Map<Long, ModelEntry> working, final Long activeId, final ChatStateConfiguration configuration) {
        final Map<Long, ChatParams> profiles = new LinkedHashMap<>();
        final List<ModelRegistration> registrations = models.entrySet().stream().map(item -> {
            final ModelEntry model = item.getValue();
            profiles.put(item.getKey(), describeProfile(model.getDefaultChatParams(), working.get(item.getKey())));
            return new ModelRegistration(item.getKey(), model.getLabel(), model.getPath(), model.getGpuLayers(),
                    model.getPurpose(), ModelCatalogService.describeTtsDescriptionRules(model),
                    model.getSummaryParams(), model.getTtsParams());
        }).toList();
        final ChatParams unassigned = state.getUnassignedChatParams();
        final ChatParams active = activeId == null
                ? describeProfile(unassigned, null)
                : profiles.get(activeId);
        final var messages = state.getMessages();
        final Map<Long, Integer> positions = new LinkedHashMap<>();
        for (int index = 0; index < messages.size(); index++) {
            positions.put(messages.get(index).getId(), index);
        }
        final var summaries = state.getSummaries().stream()
                .map(summary -> new ChatSummaryGroup(summary.getContent(), summary.getMessages().stream()
                        .map(message -> positions.get(message.getId())).sorted().toList()))
                .toList();
        return new ChatStateView(state.getId(), state.getTimestamp(), activeId, active, profiles,
                registrations, configuration, messages, summaries);
    }

    /** @param source profile to serialize
     * @param model registration used in the response
     * @return detached profile with the response's registration ID */
    private static ChatParams describeProfile(final ChatParams source, final ModelEntry model) {
        final ChatParams profile = new ChatParams(source);
        profile.setId(source.getId());
        profile.setModelEntry(model);
        return profile;
    }

    /** @param rule saved rule
     * @param restoredIds IDs in the restored catalog
     * @return rule referencing the working catalog */
    private static ChatFlowRuleSettings remapRule(final ChatFlowRuleSettings rule, final Map<Long, Long> restoredIds) {
        final List<Long> previous = rule.previousModels().stream()
                .map(id -> restoredIds.getOrDefault(id, id))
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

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
import java.util.Set;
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

    /** Storage for model copies that belong to a saved state. */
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
     * Lists saved states without their transcripts or weights.
     *
     * @param year optional calendar year
     * @return saved state metadata
     */
    public List<ChatStateIdentifier> identifiers(final Integer year) {
        return states.findByYear(year);
    }

    /**
     * @param id state to rename
     * @param name optional display name
     */
    @Transactional
    public void rename(final Long id, final String name) {
        if (states.rename(id, ChatState.normalizeName(name)) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "State not found");
        }
    }

    /**
     * Detaches saved state relationships before removing the owned model copies.
     *
     * @param id state to delete
     */
    @Transactional
    public void delete(final Long id) {
        final ChatState state = requireState(id);
        state.setFeatureSlots(null);
        state.setChatFlow(null);
        states.flush();
        states.delete(state);
    }

    /**
     * Saves a complete and independent copy of the current application state.
     *
     * @param request active profile and transcript
     * @return new saved state
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ChatStateView save(final SaveChatStateRequest request) {
        if (request.chatParams() == null) {
            throw new IllegalArgumentException("Chat settings are required");
        }
        final Long activeId = request.modelEntryId();
        final Map<Long, ModelEntry> registrations = new LinkedHashMap<>();
        catalog.list().forEach(model -> registrations.put(model.getId(), model));
        if (activeId != null && !registrations.containsKey(activeId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Model entry not found");
        }
        final ChatState state = saveTranscript(request);
        final var copies = copyModels(state, registrations, request);
        state.setFeatureSlots(copySlots(copies));
        state.setChatFlow(copyFlow(copies));
        state.setSelectedModelId(activeId);
        states.flush();
        return describe(state, copies, registrations, activeId, savedConfiguration(state), Map.of());
    }

    /**
     * Persists the transcript first so copied registrations can reference its state ID.
     *
     * @param request conversation to save
     * @return owning saved state
     */
    private ChatState saveTranscript(final SaveChatStateRequest request) {
        final ChatParams unassigned = request.modelEntryId() == null ? new ChatParams(request.chatParams()) : null;
        final ChatState state = new ChatState(LocalDateTime.now(), unassigned);
        state.configure(request.name(), request.preferences(), request.draftReferences());
        copyTranscript(request.messages(), state);
        copySummaries(request.summaries(), state);
        states.saveAndFlush(state);
        return state;
    }

    /**
     * Copies catalog entries in order, using the live settings for the selected model.
     *
     * @param state owning saved state
     * @param registrations working models in catalog order
     * @param request active profile and selection
     * @return saved registrations keyed by their original IDs
     */
    private Map<Long, ModelEntry> copyModels(final ChatState state, final Map<Long, ModelEntry> registrations,
            final SaveChatStateRequest request) {
        final Map<Long, ModelEntry> copies = new LinkedHashMap<>();
        for (final ModelEntry model : registrations.values()) {
            final Long id = model.getId();
            final ChatParams profile = id.equals(request.modelEntryId()) ? request.chatParams() : model.getDefaultChatParams();
            final ModelEntry copy = new ModelEntry(model.getLabel(), model.getPath(), model.getGpuLayers(),
                    model.getPurpose());
            copy.setSourceModelId(id);
            copy.setCatalogOrder(copies.size());
            copy.setDefaultChatParams(new ChatParams(profile == null ? catalog.builtInChatParams(model) : profile));
            copy.copyModelParams(model);
            copy.copySpeechData(model);
            state.addModelEntry(copy);
            copies.put(id, modelEntries.save(copy));
        }
        return copies;
    }

    /**
     * Points every assigned feature at a saved model.
     *
     * @param copies saved models indexed by working ID
     * @return independent feature assignments
     */
    private FeatureSlots copySlots(final Map<Long, ModelEntry> copies) {
        final FeatureSlots slots = catalog.getFeatureSlots();
        final var savedSlots = new FeatureSlots();
        savedSlots.configure(slots.getEncoderScope(), slots.getTtsScope(), slots.getLoadOrder());
        for (final FeatureSlot slot : FeatureSlot.values()) {
            final ModelEntry entry = slot.read.apply(slots);
            if (entry != null) {
                slot.assign.accept(savedSlots, resolveReference(copies, entry.getId()));
            }
        }
        return savedSlots;
    }

    /**
     * Copies routing rules with references into the saved catalog.
     *
     * @param copies saved models indexed by working ID
     * @return independent chat flow
     */
    private ChatFlow copyFlow(final Map<Long, ModelEntry> copies) {
        final ChatFlow flow = new ChatFlow();
        flow.setRules(chatFlow.list().stream().map(rule -> ChatFlowService.copyRule(rule, copies)).toList());
        return flow;
    }

    /**
     * Replaces the working configuration with copies from the selected saved state.
     *
     * @param id saved state ID
     * @return transcript and restored working configuration
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public ChatStateView restore(final Long id) {
        final ChatState state = requireState(id);
        final List<ModelEntry> before = catalog.list();
        final Map<Long, Long> restoredIds = new LinkedHashMap<>();
        final var working = restoreModels(savedModels(state), before, restoredIds);
        final var restoredSlots = restoreConfiguration(savedConfiguration(state), restoredIds, working);

        // Flush replacement references before deleting registrations absent from the saved state.
        states.flush();
        for (final ModelEntry old : before) {
            if (!working.containsKey(old.getId())) {
                catalog.delete(old.getId());
            }
        }
        final Long activeId = resolveReference(restoredIds, state.getSelectedModelId());
        final Long selectedId = activeId != null ? activeId : working.values().stream()
                .filter(model -> model.getPurpose() == ModelPurpose.CHAT).findFirst().map(ModelEntry::getId).orElse(null);
        return describe(state, working, working, selectedId, new ChatStateConfiguration(restoredSlots, chatFlow.list()),
                restoredIds);
    }

    /**
     * Rebuilds the working catalog and records the ID of each restored registration.
     *
     * @param saved state registrations in catalog order
     * @param before registrations present when restoration started
     * @param restoredIds destination for the original-to-working ID mapping
     * @return working registrations in saved order
     */
    private Map<Long, ModelEntry> restoreModels(final Map<Long, ModelEntry> saved, final List<ModelEntry> before,
            final Map<Long, Long> restoredIds) {
        final Map<Long, ModelEntry> working = new LinkedHashMap<>();
        for (final var item : saved.entrySet()) {
            final Long originalId = item.getKey();
            final Long retainedId = retainedId(originalId, before, saved.keySet(), working.keySet());
            final ModelEntry restored = restoreModel(item.getValue(), retainedId, working.size());
            restoredIds.put(originalId, restored.getId());
            working.put(restored.getId(), restored);
        }
        return working;
    }

    /**
     * Prefers the original registration, then a previous restore that no other entry needs.
     *
     * @param originalId working ID at save time
     * @param before catalog at the start of restoration
     * @param saved IDs reserved by the saved state
     * @param used IDs already assigned in this restore
     * @return reusable ID, or null to create a registration
     */
    private static Long retainedId(final Long originalId, final List<ModelEntry> before, final Set<Long> saved,
            final Set<Long> used) {
        if (before.stream().anyMatch(model -> originalId.equals(model.getId()))) {
            return originalId;
        }
        return before.stream().filter(model -> originalId.equals(model.getSourceModelId()))
                .map(ModelEntry::getId).filter(id -> !saved.contains(id) && !used.contains(id))
                .findFirst().orElse(null);
    }

    /**
     * Recreates one working registration from the saved settings and speech rules.
     *
     * @param copy saved registration
     * @param retainedId registration to reuse, if present
     * @param order position in the restored catalog
     * @return working registration
     */
    private ModelEntry restoreModel(final ModelEntry copy, final Long retainedId, final int order) {
        final ModelEntry restored = catalog.save(retainedId, new ModelEntryRequest(
                copy.getLabel(), copy.getPath(), copy.getGpuLayers(), copy.getPurpose()));
        if (retainedId == null) {
            restored.setSourceModelId(copy.getSourceModelId());
        }
        restored.setCatalogOrder(order);
        restored.copySpeechData(copy);
        catalog.saveDefaults(restored.getId(), new ChatParams(copy.getDefaultChatParams()));
        restored.copyModelParams(copy);
        return restored;
    }

    /**
     * Rebinds feature assignments and routing rules to restored working IDs.
     *
     * @param settings saved feature and routing configuration
     * @param restoredIds mapping from saved IDs to working IDs
     * @param working restored registrations
     * @return effective feature assignments
     */
    private FeatureSlotsRequest restoreConfiguration(final ChatStateConfiguration settings,
            final Map<Long, Long> restoredIds, final Map<Long, ModelEntry> working) {
        final FeatureSlotsRequest slots = settings.featureSlots();
        final FeatureSlotsRequest restored = FeatureSlot.remap(slots, id -> resolveReference(restoredIds, id));
        catalog.saveFeatureSlots(restored);
        chatFlow.restore(settings.chatFlow().stream().map(rule -> remapRule(rule, restoredIds)).toList(), working);
        return restored;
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
     * Copies the ordered transcript into the saved state.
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

    /**
     * Rebuilds summary groups from positions in the copied transcript.
     *
     * @param summaries incoming groups
     * @param state saved state with its copied transcript
     */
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
            final var originals = summary.messageIndexes().stream()
                    .map(index -> summaryMessage(index, messages, assigned)).toList();
            state.getSummaries().add(new ChatSummary(summary.content(), originals, summary.details()));
        }
    }

    /**
     * Claims a conversation message for exactly one summary group.
     *
     * @param index position in the transcript
     * @param messages copied transcript
     * @param assigned positions already claimed
     * @return message referenced by the summary
     */
    private static ChatMessage summaryMessage(final Integer index, final List<ChatMessage> messages,
            final Set<Integer> assigned) {
        if (index == null || index < 0 || index >= messages.size() || !assigned.add(index)
                || messages.get(index).getRole() == ChatMessageRole.SYSTEM || messages.get(index).hasImage()) {
            throw new IllegalArgumentException("A summary must refer to distinct conversation messages");
        }
        return messages.get(index);
    }

    /**
     * Indexes a saved state in catalog order, including legacy entries without an explicit position.
     *
     * @param state saved state
     * @return registrations indexed by the IDs in use when the state was saved
     */
    private static Map<Long, ModelEntry> savedModels(final ChatState state) {
        final Map<Long, ModelEntry> models = new LinkedHashMap<>();
        final var ordered = state.getModelEntries().stream().sorted(Comparator.comparing(ModelEntry::getCatalogOrder,
                Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(ChatStateService::sourceId)).toList();
        for (final var model : ordered) {
            if (models.put(sourceId(model), model) != null || model.getDefaultChatParams() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The saved model catalog is incomplete");
            }
        }
        return models;
    }

    /**
     * Projects saved relationships onto the IDs used when the state was saved.
     *
     * @param state saved state
     * @return configuration projected from its relationships
     */
    private static ChatStateConfiguration savedConfiguration(final ChatState state) {
        final FeatureSlots slots = state.getFeatureSlots();
        return new ChatStateConfiguration(FeatureSlot.describe(slots, ChatStateService::sourceId),
                state.getChatFlow().getRules().stream().map(ChatFlowService::describe).toList());
    }

    /**
     * Creates the HTTP representation of a saved state or restored catalog.
     *
     * @param state source transcript
     * @param models models supplying profile and rule values, keyed by their working catalog ID
     * @param working working registrations used as model references in the response
     * @param activeId selected registration ID
     * @param configuration effective slots and rules
     * @param restoredIds registration ID changes to apply to images and summaries
     * @return HTTP state data
     */
    private static ChatStateView describe(final ChatState state, final Map<Long, ModelEntry> models,
            final Map<Long, ModelEntry> working, final Long activeId, final ChatStateConfiguration configuration,
            final Map<Long, Long> restoredIds) {
        final Map<Long, ChatParams> profiles = new LinkedHashMap<>();
        models.forEach((id, model) -> profiles.put(id, describeProfile(model.getDefaultChatParams(), working.get(id))));
        final ChatParams active = activeId == null
                ? describeProfile(state.getUnassignedChatParams(), null) : profiles.get(activeId);
        return new ChatStateView(state.getId(), state.getTimestamp(), activeId, active, profiles,
                describeRegistrations(models), configuration,
                state.getMessages().stream().map(message -> message.restoreImageModel(restoredIds)).toList(),
                describeSummaries(state, restoredIds), state.getName(),
                state.getPreferences() == null ? null : state.getPreferences().restore(restoredIds),
                List.copyOf(state.getDraftReferences()));
    }

    /**
     * Exposes the working IDs for the registration settings displayed in the browser.
     *
     * @param models registrations in catalog order
     * @return model settings for the state view
     */
    private static List<ModelRegistration> describeRegistrations(final Map<Long, ModelEntry> models) {
        return models.entrySet().stream().map(item -> {
            final ModelEntry model = item.getValue();
            return new ModelRegistration(item.getKey(), model.getLabel(), model.getPath(), model.getGpuLayers(),
                    model.getPurpose(), ModelCatalogService.describeTtsDescriptionRules(model),
                    model.getSummaryParams(), model.getScenePromptParams(), model.getTtsParams(),
                    model.getAdapterWeight(), model.getFluxParams());
        }).toList();
    }

    /**
     * Converts persisted message references to ordered transcript positions.
     *
     * @param state saved conversation
     * @param restoredIds original and restored registration IDs
     * @return summary groups for the browser
     */
    private static List<ChatSummaryGroup> describeSummaries(final ChatState state, final Map<Long, Long> restoredIds) {
        final var messages = state.getMessages();
        final Map<Long, Integer> positions = new LinkedHashMap<>();
        for (int index = 0; index < messages.size(); index++) {
            positions.put(messages.get(index).getId(), index);
        }
        return state.getSummaries().stream()
                .map(summary -> new ChatSummaryGroup(summary.getContent(), summary.getMessages().stream()
                        .map(message -> positions.get(message.getId())).sorted().toList(),
                        summary.getDetails() == null ? null : summary.getDetails().restoreModel(restoredIds)))
                .toList();
    }

    /**
     * Creates a detached profile that references a working registration.
     *
     * @param source profile to serialize
     * @param model registration used in the response
     * @return detached profile with the response's registration ID
     */
    private static ChatParams describeProfile(final ChatParams source, final ModelEntry model) {
        final ChatParams profile = new ChatParams(source);
        profile.setId(source.getId());
        profile.setModelEntry(model);
        return profile;
    }

    /**
     * Translates a saved routing rule into the restored catalog's ID space.
     *
     * @param rule saved rule
     * @param restoredIds IDs in the restored catalog
     * @return rule referencing the working catalog
     */
    private static ChatFlowRuleSettings remapRule(final ChatFlowRuleSettings rule, final Map<Long, Long> restoredIds) {
        final List<Long> previous = rule.previousModels().stream()
                .map(id -> restoredIds.getOrDefault(id, id))
                .toList();
        return new ChatFlowRuleSettings(null, previous, rule.emotions(),
                restoredIds.getOrDefault(rule.targetModelId(), rule.targetModelId()));
    }

    /**
     * Reads the catalog identity preserved on a saved registration.
     *
     * @param model saved model
     * @return original catalog ID
     */
    private static Long sourceId(final ModelEntry model) {
        if (model != null && model.getSourceModelId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A saved model is missing its original ID");
        }
        return model == null ? null : model.getSourceModelId();
    }

    /**
     * Preserves explicitly disabled slots but never silently drops an assigned model.
     * A broken reference rolls back the entire save or restore transaction.
     *
     * @param <T> registration or its restored ID
     * @param references complete mapping for this state
     * @param id original ID, or null for an unassigned slot
     * @return corresponding registration or ID
     */
    private static <T> T resolveReference(final Map<Long, T> references, final Long id) {
        if (id == null) {
            return null;
        }
        final T reference = references.get(id);
        if (reference == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A selected model is missing from the catalog");
        }
        return reference;
    }
}

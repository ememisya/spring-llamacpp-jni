package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.TtsDescriptionRule;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.model.TtsDescriptionRuleSettings;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.repository.FeatureSlotsRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.nio.file.Path;
import java.util.List;
import java.util.function.UnaryOperator;
import org.hibernate.Hibernate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Manages the saved models and their reusable generation settings. */
@Service
public class ModelCatalogService {

    /** Persistent model entries. */
    private final ModelEntryRepository models;

    /** Configured model assignments for each feature. */
    private final FeatureSlotsRepository featureSlots;

    /** Parameter snapshots with references to catalog entries. */
    private final ChatParamsRepository chatParams;

    /**
     * Creates the model catalog service.
     *
     * @param models model catalog repository
     * @param featureSlots feature slots repository
     * @param chatParams chat parameter repository
     */
    public ModelCatalogService(final ModelEntryRepository models, final FeatureSlotsRepository featureSlots,
            final ChatParamsRepository chatParams) {
        this.models = models;
        this.featureSlots = featureSlots;
        this.chatParams = chatParams;
    }

    /**
     * Lists the registrations available outside saved snapshots.
     *
     * @return working catalog in its saved order
     */
    public List<ModelEntry> list() {
        return models.listWorkingModels();
    }

    /**
     * Finds the model a caller requested.
     *
     * @param id model entry ID
     * @return registered model
     */
    public ModelEntry requireModel(final Long id) {
        return models.findByIdAndSnapshotStateIsNull(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Model entry not found"));
    }

    /**
     * Prefers a chat registration when choosing the initial model.
     *
     * @return the first chat model, or the first available registration
     */
    public Long defaultModelId() {
        final List<ModelEntry> entries = list();
        return entries.stream().filter(entry -> entry.getPurpose() == ModelPurpose.CHAT)
                .findFirst().or(() -> entries.stream().findFirst())
                .map(ModelEntry::getId).orElse(null);
    }

    /**
     * Registers or edits a model.
     *
     * @param id ID to edit, or null to create
     * @param request model loading settings
     * @return saved entry
     */
    @Transactional
    public ModelEntry save(final Long id, final ModelEntryRequest request) {
        final ModelEntryRequest settings = validatedSettings(request);
        if (id == null) {
            return models.save(new ModelEntry(settings.label(), settings.path(), settings.gpuLayers(), settings.purpose()));
        }
        return updateRegistration(id, settings);
    }

    /**
     * Validates loading options and fills in defaults before touching the catalog.
     *
     * @param request supplied model settings
     * @return normalized registration
     */
    private static ModelEntryRequest validatedSettings(final ModelEntryRequest request) {
        if (request.label() == null || request.label().isBlank()
                || request.label().strip().length() > 255) {
            throw new IllegalArgumentException("Enter a model label of up to 255 characters");
        }
        if (request.path() == null || request.path().isBlank()
                || request.path().strip().length() > 4096) {
            throw new IllegalArgumentException("Enter a GGUF file path of up to 4096 characters");
        }
        final String path = Path.of(request.path().strip()).toString();
        final int layers = request.gpuLayers() == null ? 0 : request.gpuLayers();
        if (layers < -1) {
            throw new IllegalArgumentException("GPU layers must be -1 or a non-negative integer");
        }
        final ModelPurpose purpose = request.purpose() == null ? ModelPurpose.CHAT : request.purpose();
        return new ModelEntryRequest(request.label().strip(), path, layers, purpose);
    }

    /**
     * Updates a locked registration, dropping assignments invalidated by a role change.
     *
     * @param id working registration ID
     * @param settings validated loading options
     * @return managed registration
     */
    private ModelEntry updateRegistration(final Long id, final ModelEntryRequest settings) {
        final ModelEntry model = requireModelForUpdate(id);
        if (model.getPurpose() != settings.purpose()) {
            featureSlots.clearModel(id);
        }
        model.configure(settings.label(), settings.path(), settings.gpuLayers(), settings.purpose());
        return model;
    }

    /**
     * Patches a locked registration without replacing its database identity.
     *
     * @param id registered model ID
     * @param patch changes to model loading settings
     * @return updated model entry
     */
    @Transactional
    public ModelEntry patchEntry(final Long id, final UnaryOperator<ModelEntry> patch) {
        final ModelEntry current = Hibernate.unproxy(requireModelForUpdate(id), ModelEntry.class);
        final ModelEntry updated = patch.apply(current);
        if (updated == current) {
            return current;
        }
        final ModelEntry saved = save(id, new ModelEntryRequest(updated.getLabel(), updated.getPath(),
                updated.getGpuLayers(), updated.getPurpose()));
        saved.copyModelParams(updated);
        return saved;
    }

    /**
     * Removes a registration after detaching any saved chats and clearing speech assignments.
     *
     * @param id model entry ID
     */
    @Transactional
    public void delete(final Long id) {
        final ModelEntry model = requireModelForUpdate(id);
        featureSlots.clearModel(id);
        chatParams.detachModel(id);
        models.delete(model);
    }

    /**
     * Resolves the active slots, falling back to catalog defaults before the first save.
     *
     * @return effective feature slots
     */
    @Transactional(readOnly = true)
    public FeatureSlots getFeatureSlots() {
        return featureSlots.findById(1).orElseGet(() -> {
            final List<ModelEntry> entries = list();
            return new FeatureSlots(firstModelFor(entries, ModelPurpose.BERT_ENCODER),
                    firstModelFor(entries, ModelPurpose.T5_ENCODER), firstModelFor(entries, ModelPurpose.TTS));
        });
    }

    /**
     * Stores explicit assignments, including any stages the user has turned off.
     *
     * @param selection model ID for each stage
     * @return saved assignments
     */
    @Transactional
    public FeatureSlots saveFeatureSlots(final FeatureSlotsRequest selection) {
        final ModelEntry bert = requireFeatureModel(selection.bertModelId(), ModelPurpose.BERT_ENCODER);
        final ModelEntry t5 = requireFeatureModel(selection.t5ModelId(), ModelPurpose.T5_ENCODER);
        final ModelEntry tts = requireFeatureModel(selection.ttsModelId(), ModelPurpose.TTS);
        final FeatureSlots slots = new FeatureSlots(bert, t5, tts,
                selection.encoderScope(), selection.ttsScope(), selection.loadOrder());
        slots.setSummaryModel(requireFeatureModel(selection.summaryModelId(), ModelPurpose.SUMMARY));
        featureSlots.saveSelection(selection.bertModelId(), selection.t5ModelId(), selection.ttsModelId(),
                slots.getEncoderScope().name(), slots.getTtsScope().name(), slots.getLoadOrder().name(),
                selection.summaryModelId());
        return slots;
    }

    /**
     * Applies editor changes to the effective feature assignments.
     *
     * @param patch changes to the working feature slots
     * @return saved assignments
     */
    @Transactional
    public FeatureSlots patchFeatureSlots(final UnaryOperator<FeatureSlotsRequest> patch) {
        final FeatureSlots slots = getFeatureSlots();
        final var current = new FeatureSlotsRequest(slots.getBertModelId(), slots.getT5ModelId(), slots.getTtsModelId(),
                slots.getEncoderScope(), slots.getTtsScope(), slots.getLoadOrder(), slots.getSummaryModelId());
        final FeatureSlotsRequest updated = patch.apply(current);
        return updated == current ? slots : saveFeatureSlots(updated);
    }

    /**
     * Finds the default entry in catalog order.
     *
     * @param entries ordered model catalog
     * @param purpose speech stage
     * @return model entry, or null for an empty slot
     */
    private ModelEntry firstModelFor(final List<ModelEntry> entries, final ModelPurpose purpose) {
        return entries.stream().filter(entry -> entry.getPurpose() == purpose)
                .findFirst().orElse(null);
    }

    /**
     * Validates the role and locks the model against concurrent edits while saving the slots.
     *
     * @param id selected model ID, or null to skip the stage
     * @param purpose required model role
     * @return matching model, or null for an empty slot
     */
    private ModelEntry requireFeatureModel(final Long id, final ModelPurpose purpose) {
        if (id == null) {
            return null;
        }
        final ModelEntry model = requireModelForUpdate(id);
        if (model.getPurpose() != purpose) {
            throw new IllegalArgumentException("The selected model does not have the required role: " + purpose);
        }
        return model;
    }

    /**
     * Returns the generation defaults for a model.
     *
     * @param id model entry ID
     * @return saved settings or built-in defaults
     */
    @Transactional(readOnly = true)
    public ChatParams getDefaults(final Long id) {
        final ModelEntry model = requireModel(id);
        final ChatParams defaults = model.getDefaultChatParams();
        return defaults == null ? builtInChatParams(model) : Hibernate.unproxy(defaults, ChatParams.class);
    }

    /**
     * Initializes generation settings for the registration's model family.
     *
     * @param model registered model
     * @return its built-in profile before any settings have been saved
     */
    ChatParams builtInChatParams(final ModelEntry model) {
        final ChatParams params = new ChatParams();
        switch (model.getPurpose()) {
            case BERT_ENCODER, T5_ENCODER -> {
                params.setContextSize(512);
                params.setBatchSize(512);
            }
            case TTS -> {
                params.setContextSize(4096);
                params.setBatchSize(512);
                params.setTemperature(1.0f);
                params.setTopK(150);
                params.setMaxTokens(0);
            }
            default -> { }
        }
        params.setModelEntry(model);
        return params;
    }

    /**
     * Saves reusable generation defaults for a model.
     *
     * @param id model entry ID
     * @param params settings to save
     * @return saved settings
     */
    @Transactional
    public ChatParams saveDefaults(final Long id, final ChatParams params) {
        final ModelEntry model = requireModelForUpdate(id);
        params.setId(null);
        params.setModelEntry(model);
        model.setDefaultChatParams(params);
        return params;
    }

    /**
     * Updates only the generation settings on the locked profile.
     *
     * @param id registered model ID
     * @param patch changes to its generation defaults
     * @return saved defaults
     */
    @Transactional
    public ChatParams patchDefaults(final Long id, final UnaryOperator<ChatParams> patch) {
        final ModelEntry model = requireModelForUpdate(id);
        final ChatParams saved = model.getDefaultChatParams();
        final ChatParams current = saved == null ? builtInChatParams(model) : Hibernate.unproxy(saved, ChatParams.class);
        final ChatParams updated = patch.apply(current);
        if (updated != current) {
            current.applySettings(updated);
            model.setDefaultChatParams(current);
        }
        return current;
    }

    /**
     * Reads the model's speech rules in first-match order.
     *
     * @param id Parler model ID
     * @return speech descriptions in priority order
     */
    @Transactional(readOnly = true)
    public List<TtsDescriptionRuleSettings> getTtsDescriptionRules(final Long id) {
        final ModelEntry model = requireModel(id);
        requireTtsPurpose(model);
        return describeTtsDescriptionRules(model);
    }

    /**
     * Validates the edited descriptions before replacing the managed rule list.
     *
     * @param id registered Parler model ID
     * @param patch changes to its ordered speech rules
     * @return updated rules
     */
    @Transactional
    public List<TtsDescriptionRuleSettings> patchTtsDescriptionRules(final Long id,
            final UnaryOperator<List<TtsDescriptionRuleSettings>> patch) {
        final ModelEntry model = requireModelForUpdate(id);
        requireTtsPurpose(model);
        final List<TtsDescriptionRuleSettings> current = describeTtsDescriptionRules(model);
        final List<TtsDescriptionRuleSettings> rules = patch.apply(current);
        if (rules == current) {
            return current;
        }
        model.setTtsDescriptionRules(rules.stream().map(rule -> {
            if (rule == null || rule.description() == null || rule.description().isBlank()) {
                throw new IllegalArgumentException("Each speech rule needs a description");
            }
            EmotionConditions.validate(rule.emotions());
            return new TtsDescriptionRule(rule.description().strip(), EmotionConditions.toEntities(rule.emotions()));
        }).toList());
        return describeTtsDescriptionRules(model);
    }

    /**
     * Projects the persisted speech rules into the editor's format.
     *
     * @param model working or saved registration
     * @return speech descriptions in priority order
     */
    static List<TtsDescriptionRuleSettings> describeTtsDescriptionRules(final ModelEntry model) {
        return model.getTtsDescriptionRules().stream().map(rule -> new TtsDescriptionRuleSettings(
                rule.getDescription(), EmotionConditions.describe(rule.getEmotions()))).toList();
    }

    /**
     * Rejects speech rule edits on models without Parler support.
     *
     * @param model registration that owns the speech rules
     */
    private static void requireTtsPurpose(final ModelEntry model) {
        if (model.getPurpose() != ModelPurpose.TTS) {
            throw new IllegalArgumentException("Speech description rules belong to a Parler model");
        }
    }

    /**
     * Locks the entry before changing it or adding a saved reference to it.
     *
     * @param id model entry ID
     * @return locked model
     */
    ModelEntry requireModelForUpdate(final Long id) {
        return models.findForUpdateById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Model entry not found"));
    }
}

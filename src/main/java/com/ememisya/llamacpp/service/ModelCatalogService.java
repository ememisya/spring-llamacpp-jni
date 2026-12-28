package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.TtsDescriptionRule;
import com.ememisya.llamacpp.domain.VoiceSample;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.model.TtsDescriptionRuleSettings;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.repository.FeatureSlotsRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import com.ememisya.llamacpp.session.Workspace;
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

    /** Maximum supported token count including the Qwen chat template. */
    private static final int FLUX_CONTEXT = 4096;

    /** Persistent model entries. */
    private final ModelEntryRepository models;

    /** Configured model assignments for each feature. */
    private final FeatureSlotsRepository featureSlots;

    /** Saved parameters with references to catalog entries. */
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
     * @param id working model ID
     * @return the model's own recording or null when using its default voice
     */
    @Transactional(readOnly = true)
    public VoiceSample voiceSample(final Long id) {
        final var sample = requireModel(id).getVoiceSample();
        return sample == null ? null : Hibernate.unproxy(sample, VoiceSample.class);
    }

    /**
     * @param id working model ID
     * @param sample replacement audio or null to clear it
     * @return the persisted recording, or null when removed
     */
    @Transactional
    public VoiceSample replaceVoiceSample(final Long id, final VoiceSample sample) {
        final var model = requireModelForUpdate(id);
        if (!model.getPurpose().usesAudioProjector()) {
            throw new IllegalArgumentException("This model does not use reference recordings");
        }
        model.setVoiceSample(sample);
        models.flush();
        return sample;
    }

    /**
     * Lists the registrations available outside saved states.
     *
     * @return working catalog in its saved order
     */
    public List<ModelEntry> list() {
        return models.listWorkingModels(Workspace.key());
    }

    /**
     * Finds the model a caller requested.
     *
     * @param id model entry ID
     * @return registered model
     */
    public ModelEntry requireModel(final Long id) {
        return models.findByIdAndWorkspaceAndSavedStateIsNull(id, Workspace.key()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Model entry not found"));
    }

    /**
     * Prefers a chat registration when choosing the initial model.
     *
     * @return the first chat model, or the first independently loadable registration
     */
    public Long defaultModelId() {
        final List<ModelEntry> entries = list();
        return entries.stream().filter(entry -> entry.getPurpose() == ModelPurpose.CHAT)
                .findFirst().or(() -> entries.stream()
                        .filter(entry -> !entry.getPurpose().isImage() && !entry.getPurpose().isAudioProjector()).findFirst())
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
            final ModelEntry entry = models.save(new ModelEntry(settings.label(), settings.path(),
                    settings.gpuLayers(), settings.purpose()).forWorkspace(Workspace.key()));
            // Fill newly registered module roles without replacing existing selections.
            if ((entry.getPurpose().isFlux() || entry.getPurpose().isAudioProjector())
                    && models.countByPurposeAndWorkspaceAndSavedStateIsNull(entry.getPurpose(), Workspace.key()) == 1) {
                featureSlots.findByWorkspace(Workspace.key()).ifPresent(slots -> FeatureSlot.fillAvailable(slots, entry));
            }
            return entry;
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
            throw new IllegalArgumentException("Enter a model file path of up to 4096 characters");
        }
        final String path = Path.of(request.path().strip()).toString();
        final ModelPurpose purpose = request.purpose() == null ? ModelPurpose.CHAT : request.purpose();
        final int layers = purpose.isAudioProjector() || request.gpuLayers() == null ? -1 : request.gpuLayers();
        if (layers < -1) {
            throw new IllegalArgumentException("GPU layers must be -1 or a non-negative integer");
        }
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
            featureSlots.findByWorkspace(Workspace.key()).ifPresent(slots -> FeatureSlot.clear(slots, id));
            if (settings.purpose() == ModelPurpose.FLUX_ENCODER && model.getDefaultChatParams() != null) {
                model.getDefaultChatParams().setContextSize(FLUX_CONTEXT);
            }
        }
        model.configure(settings.label(), settings.path(), settings.gpuLayers(), settings.purpose());
        return model;
    }

    /**
     * Patches a locked registration without replacing its database identity.
     *
     * @param id registered model ID
     * @param patch changes to model loading settings
     * @param profileChanged whether an active profile is being replaced
     * @return updated model entry
     */
    @Transactional
    public ModelEntry patchEntry(final Long id, final UnaryOperator<ModelEntry> patch, final boolean profileChanged) {
        final ModelEntry current = Hibernate.unproxy(requireModelForUpdate(id), ModelEntry.class);
        final ModelEntry updated = patch.apply(current);
        if (updated == current) {
            return current;
        }
        final ModelEntry saved = save(id, new ModelEntryRequest(updated.getLabel(), updated.getPath(),
                updated.getGpuLayers(), updated.getPurpose()));
        saved.applyModelEdits(updated, profileChanged);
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
        featureSlots.findByWorkspace(Workspace.key()).ifPresent(slots -> FeatureSlot.clear(slots, id));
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
        return featureSlots.findByWorkspace(Workspace.key()).orElseGet(() -> {
            final var slots = new FeatureSlots();
            list().forEach(entry -> FeatureSlot.fillAvailable(slots, entry));
            return slots;
        });
    }

    /**
     * @param slot audio projector required by the selected speech architecture
     * @return initialized registration for native graph loading
     */
    @Transactional(readOnly = true)
    ModelEntry requireSpeechProjector(final FeatureSlot slot) {
        final ModelEntry entry = slot.read.apply(getFeatureSlots());
        if (entry == null || !matches(entry, slot.purpose)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Select the matching mmproj model in Feature Slots under Text-to-Speech.");
        }
        return Hibernate.unproxy(entry, ModelEntry.class);
    }

    /**
     * Stores explicit assignments, including any stages the user has turned off.
     *
     * @param selection model ID for each stage
     * @return saved assignments
     */
    @Transactional
    public FeatureSlots saveFeatureSlots(final FeatureSlotsRequest selection) {
        final var slots = featureSlots.findByWorkspace(Workspace.key()).orElseGet(() -> new FeatureSlots().forWorkspace(Workspace.key()));
        for (final FeatureSlot slot : FeatureSlot.values()) {
            final Long id = slot.selected.apply(selection);
            slot.assign.accept(slots, requireFeatureModel(id, slot.purpose));
        }
        slots.configure(selection.encoderScope(), selection.ttsScope(), selection.loadOrder());
        return featureSlots.save(slots);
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
        final var current = FeatureSlot.describe(slots, ModelEntry::getId);
        final FeatureSlotsRequest updated = patch.apply(current);
        return updated == current ? slots : saveFeatureSlots(updated);
    }

    /**
     * A text model and its sampler settings resolved in the same transaction.
     * @param model scene prompt or upsampler registration
     * @param profile detached generation settings
     */
    public record PromptModel(ModelEntry model, ChatParams profile) {
    }

    /**
     * Image registrations resolved together before native inference starts.
     * @param encoder transformer-specific text encoder
     * @param model FLUX transformer
     * @param vae autoencoder
     * @param tokenLimit active encoder's prompt limit
     * @param clip additional FLUX.1 text encoder
     * @param upsampler optional FLUX prompt upsampler and its own sampler settings
     * @param lora optional transformer adapter
     */
    public record ImageModels(ModelEntry encoder, ModelEntry model, ModelEntry vae, int tokenLimit,
            ModelEntry clip, PromptModel upsampler, ModelEntry lora) {
    }

    /** @return the explicitly assigned scene prompt model */
    @Transactional(readOnly = true)
    public PromptModel requireScenePromptModel() {
        return promptModel(imageStage(getFeatureSlots().getScenePromptModel(), ModelPurpose.SCENE_PROMPT));
    }

    /**
     * @param model validated text model
     * @return the registration and a copy of its generation profile
     */
    private PromptModel promptModel(final ModelEntry model) {
        return new PromptModel(model, new ChatParams(defaultsFor(model)));
    }

    /** @return the active image pipeline, initialized while its JPA session is open */
    @Transactional(readOnly = true)
    public ImageModels requireImageModels() {
        final FeatureSlots slots = getFeatureSlots();
        final ModelEntry model = imageStage(slots.getFluxModel(), ModelPurpose.FLUX);
        final int version = model.getPurpose().fluxVersion();
        final ModelEntry encoder = switch (version) {
            case 1 -> imageStage(slots.getFluxT5(), ModelPurpose.FLUX_T5);
            case 2 -> model.getPurpose() == ModelPurpose.FLUX_2
                    ? imageStage(slots.getFluxMistral(), ModelPurpose.FLUX_MISTRAL)
                    : imageStage(slots.getFluxQwen(), ModelPurpose.FLUX_QWEN);
            default -> imageStage(slots.getFluxEncoder(), ModelPurpose.FLUX_ENCODER);
        };
        final ModelEntry vae = version == 1 ? imageStage(slots.getFlux1Vae(), ModelPurpose.FLUX_1_VAE)
                : imageStage(slots.getFluxVae(), ModelPurpose.FLUX_VAE);
        final ModelEntry clip = version == 1 ? imageStage(slots.getFluxClip(), ModelPurpose.FLUX_CLIP) : null;
        // Both optional stages apply to every family, regardless of where the prompt came from.
        final ModelEntry pup = optionalImageStage(slots.getFluxPup(), ModelPurpose.FLUX_PUP);
        final ModelEntry lora = optionalImageStage(slots.getFluxLora(), ModelPurpose.FLUX_LORA);
        final int limit = version != 3 ? 512 : encoder.getDefaultChatParams() == null
                ? FLUX_CONTEXT : encoder.getDefaultChatParams().getContextSize();
        return new ImageModels(encoder, model, vae, limit, clip, pup == null ? null : promptModel(pup), lora);
    }

    /**
     * @param entry optional assignment
     * @param purpose expected image stage
     * @return initialized registration, or null for a disabled slot
     */
    private static ModelEntry optionalImageStage(final ModelEntry entry, final ModelPurpose purpose) {
        return entry == null ? null : imageStage(entry, purpose);
    }

    /**
     * @param entry candidate registration
     * @param purpose requested slot
     * @return whether this slot accepts the registration
     */
    private static boolean matches(final ModelEntry entry, final ModelPurpose purpose) {
        return entry.getPurpose().slotPurpose() == purpose;
    }

    /**
     * @param entry assigned registration
     * @param purpose expected image stage
     * @return initialized model and its settings
     */
    private static ModelEntry imageStage(final ModelEntry entry, final ModelPurpose purpose) {
        if (entry == null || !matches(entry, purpose)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Add the " + purpose + " model and select it in Feature Slots before generating images.");
        }
        return Hibernate.unproxy(entry, ModelEntry.class);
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
        if (!matches(model, purpose)) {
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
        return defaultsFor(requireModel(id));
    }

    /**
     * @param model registration already resolved in the current transaction
     * @return saved or built-in generation settings
     */
    private ChatParams defaultsFor(final ModelEntry model) {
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
            case FLUX_PUP -> {
                params.setSystemMessage("Rewrite the request as one precise image caption. Preserve the subject, wording "
                        + "of visible text, relationships and any references. Describe composition, lighting, color, "
                        + "materials and perspective. Return only the caption, without commentary.");
                params.setContextSize(8192);
                params.setBatchSize(512);
                params.setMaxTokens(3584);
                params.setSoftLimit(0);
                params.setSoftLimitPenalty(0);
                params.setTemperature(0);
                params.setDynamicTemperature(0);
                params.setTopK(1);
                params.setDryMultiplier(0);
                params.setRepeatPenalty(1);
                params.setPresencePenalty(1.5f);
                params.setPenaltyLastN(8192);
                params.setFreqPenalty(0);
            }
            case FLUX_ENCODER -> params.setContextSize(FLUX_CONTEXT);
            case BERT_ENCODER, T5_ENCODER -> {
                params.setContextSize(512);
                params.setBatchSize(512);
            }
            case TTS, POCKET_TTS, QWEN3_TTS -> {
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
        final ChatParams current = defaultsFor(model);
        final ChatParams updated = patch.apply(current);
        if (updated != current) {
            if (model.getPurpose() == ModelPurpose.FLUX_ENCODER && updated.getContextSize() > FLUX_CONTEXT) {
                throw new IllegalArgumentException("FLUX prompts support up to " + FLUX_CONTEXT + " Qwen tokens");
            }
            current.applySettings(updated);
            model.setDefaultChatParams(current);
        }
        return current;
    }

    /**
     * Reads the model's speech rules in first-match order.
     *
     * @param id speech model ID
     * @return speech descriptions in priority order
     */
    @Transactional(readOnly = true)
    public List<TtsDescriptionRuleSettings> getTtsDescriptionRules(final Long id) {
        final ModelEntry model = requireModel(id);
        requireDescriptionSupport(model);
        return describeTtsDescriptionRules(model);
    }

    /**
     * Validates the edited descriptions before replacing the managed rule list.
     *
     * @param id registered speech model ID
     * @param patch changes to its ordered speech rules
     * @return updated rules
     */
    @Transactional
    public List<TtsDescriptionRuleSettings> patchTtsDescriptionRules(final Long id,
            final UnaryOperator<List<TtsDescriptionRuleSettings>> patch) {
        final ModelEntry model = requireModelForUpdate(id);
        requireDescriptionSupport(model);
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
     * Rejects speech rule edits on models without description support.
     *
     * @param model registration that owns the speech rules
     */
    private static void requireDescriptionSupport(final ModelEntry model) {
        if (model.getPurpose().slotPurpose() != ModelPurpose.TTS || !SpeechEngine.forModel(model).descriptions) {
            throw new IllegalArgumentException("This model does not support speech descriptions");
        }
    }

    /**
     * Locks the entry before changing it or adding a saved reference to it.
     *
     * @param id model entry ID
     * @return locked model
     */
    ModelEntry requireModelForUpdate(final Long id) {
        return models.findForUpdateById(id, Workspace.key()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Model entry not found"));
    }
}

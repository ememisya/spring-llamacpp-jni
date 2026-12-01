package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelEntry.Purpose;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.repository.FeatureSlotsRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.nio.file.Path;
import java.util.List;
import org.hibernate.Hibernate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Manages the saved models and their reusable generation settings. */
@Service
public class ModelCatalogService {

    /** Default text for T5 speech conditioning. */
    private static final String DEFAULT_TTS_DESCRIPTION =
            "A speaker talks at a moderate pace in a ${emotion} tone with clear, natural audio.";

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

    /** @return working catalog in its saved order */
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

    /** @return the first chat model, or the first entry for a legacy API client */
    public Long defaultModelId() {
        final List<ModelEntry> entries = list();
        return entries.stream().filter(entry -> entry.getPurpose() == Purpose.CHAT)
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
        final Purpose purpose = request.purpose() == null ? Purpose.CHAT : request.purpose();
        final String label = request.label().strip();
        if (id == null) {
            return models.save(new ModelEntry(label, path, layers, purpose));
        }
        final ModelEntry model = requireModelForUpdate(id);
        if (model.getPurpose() != purpose) {
            featureSlots.clearModel(id);
        }
        model.configure(label, path, layers, purpose);
        return model;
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
            return new FeatureSlots(firstModelFor(entries, Purpose.BERT_ENCODER),
                    firstModelFor(entries, Purpose.T5_ENCODER), firstModelFor(entries, Purpose.TTS));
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
        final ModelEntry bert = requireFeatureModel(selection.bertModelId(), Purpose.BERT_ENCODER);
        final ModelEntry t5 = requireFeatureModel(selection.t5ModelId(), Purpose.T5_ENCODER);
        final ModelEntry tts = requireFeatureModel(selection.ttsModelId(), Purpose.TTS);
        featureSlots.saveSelection(selection.bertModelId(), selection.t5ModelId(), selection.ttsModelId());
        return new FeatureSlots(bert, t5, tts);
    }

    /**
     * Finds the default entry in catalog order.
     *
     * @param entries ordered model catalog
     * @param purpose speech stage
     * @return model entry, or null for an empty slot
     */
    private ModelEntry firstModelFor(final List<ModelEntry> entries, final Purpose purpose) {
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
    private ModelEntry requireFeatureModel(final Long id, final Purpose purpose) {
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
        if (defaults != null) {
            // Initialize the lazy settings inside the transaction before serializing.
            final ChatParams settings = Hibernate.unproxy(defaults, ChatParams.class);
            if (model.getPurpose() == Purpose.TTS && settings.getTtsDescription() == null) {
                final ChatParams effective = new ChatParams(settings);
                effective.setId(settings.getId());
                effective.setModelEntry(model);
                effective.setTtsDescription(DEFAULT_TTS_DESCRIPTION);
                return effective;
            }
            return settings;
        }
        return builtInChatParams(model);
    }

    /**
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
                params.setTtsDescription(DEFAULT_TTS_DESCRIPTION);
            }
            default -> { }
        }
        params.setScratchPad("");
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
        final ChatParams current = model.getDefaultChatParams();
        params.setId(null);
        if (params.getScratchPad() == null) {
            params.setScratchPad(current == null ? "" : current.getScratchPad());
        }
        if (params.getSystemMessage() == null && current != null) {
            params.setSystemMessage(current.getSystemMessage());
        }
        if (params.getTtsDescription() == null && model.getPurpose() == Purpose.TTS) {
            params.setTtsDescription(current == null || current.getTtsDescription() == null
                    ? DEFAULT_TTS_DESCRIPTION : current.getTtsDescription());
        }
        params.setModelEntry(model);
        model.setDefaultChatParams(params);
        return params;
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

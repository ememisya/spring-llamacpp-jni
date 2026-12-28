package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ModelSelection;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.model.TtsDescriptionRuleSettings;
import com.ememisya.llamacpp.model.patch.OrderedRules;
import com.ememisya.llamacpp.model.patch.PatchOperation;
import com.ememisya.llamacpp.model.patch.PatchOperationType;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.ememisya.llamacpp.service.ModelCatalogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REST endpoints for registering, configuring and selecting local models. */
@RestController
@RequestMapping("/v1/model-entries")
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"})
public class ModelEntryController extends AbstractPatchController {

    /** JSON properties that resolve to the first link in an ordered profile collection. */
    private static final Set<String> PROFILE_FIELDS = Set.of("summaryParams", "scenePromptParams", "ttsParams", "fluxParams");

    /** Model catalog. */
    private final ModelCatalogService catalog;

    /**
     * Creates the model configuration controller.
     *
     * @param catalog model catalog
     * @param llama optional native backend
     * @param json HTTP JSON mapper
     * @param validator patch result validator
     */
    public ModelEntryController(final ModelCatalogService catalog, final Optional<LlamaCppService> llama,
            final ObjectMapper json, final Validator validator) {
        super(json, validator, llama);
        this.catalog = catalog;
    }

    /**
     * Lists registrations available to the working chat.
     *
     * @return all registered models
     */
    @GetMapping
    public List<ModelEntry> getModelEntries() {
        // Saved copies are private to their saved conversations.
        return catalog.list();
    }

    /**
     * Registers a new model file and its loading settings.
     *
     * @param request model entry settings
     * @return new model entry
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ModelEntry postModelEntry(@RequestBody final ModelEntryRequest request) {
        // A new registration has no existing catalog ID.
        return catalog.save(null, request);
    }

    /**
     * Updates the writable loading settings of a registered model.
     *
     * @param id registered model ID
     * @param patch model loading settings patch
     * @return saved model entry
     */
    @PatchMapping(value = "/{id}", consumes = PatchOperation.MEDIA_TYPE)
    public ModelEntry patchModelEntry(@PathVariable final Long id, @RequestBody final List<PatchOperation> patch) {
        // Apply the patch while the registration is locked for update.
        final boolean profileChanged = patch.stream()
                .filter(operation -> operation != null && operation.op() != PatchOperationType.TEST)
                .map(operation -> PatchOperation.pointer(operation.path()).getMatchingProperty())
                .anyMatch(field -> field != null && PROFILE_FIELDS.contains(field));
        return catalog.patchEntry(id, model -> applyPatches(patch, model, ModelEntry.class), profileChanged);
    }

    /**
     * Removes a model registration from the catalog.
     *
     * @param id model entry ID
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteModelEntry(@PathVariable final Long id) {
        // A loaded registration also owns native weights that must be released.
        llama.ifPresentOrElse(backend -> backend.deleteModel(id), () -> catalog.delete(id));
    }

    /**
     * Resolves the initial model selection for the chat picker.
     *
     * @return model ID to select when opening the chat UI
     */
    @GetMapping("/selection")
    public ModelSelection getSelection() {
        // The picker remains usable when native inference is disabled.
        return new ModelSelection(llama.map(LlamaCppService::getSelectedModelId)
                .orElseGet(catalog::defaultModelId));
    }

    /**
     * Selects a registered model and verifies that it loads.
     *
     * @param id model entry ID
     */
    @PostMapping("/{id}/load")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void postLoad(@PathVariable final Long id) {
        // Selection succeeds only after the backend has loaded the model.
        requireBackend().selectModel(id);
    }

    /**
     * Returns the defaults for the requested model.
     *
     * @param id model entry ID
     * @return generation defaults
     */
    @GetMapping("/{id}/chat-params")
    public ChatParams getChatParams(@PathVariable final Long id) {
        // The catalog supplies role-specific defaults before the first edit.
        return catalog.getDefaults(id);
    }

    /**
     * Edits the generation profile associated with a model.
     *
     * @param id registered model ID
     * @param patch generation defaults changes
     * @return saved defaults
     */
    @PatchMapping(value = "/{id}/chat-params", consumes = PatchOperation.MEDIA_TYPE)
    public ChatParams patchChatParams(@PathVariable final Long id, @RequestBody final List<PatchOperation> patch) {
        // Keep the profile identity and model association outside the editable fields.
        return catalog.patchDefaults(id, profile -> applyPatches(patch, profile, ChatParams.class));
    }

    /**
     * Reads the ordered voice selection rules for a Parler registration.
     *
     * @param id Parler model ID
     * @return speech-description rules in priority order
     */
    @GetMapping("/{id}/tts-description-rules")
    public OrderedRules<TtsDescriptionRuleSettings> getTtsDescriptionRules(@PathVariable final Long id) {
        // The first matching rule supplies the voice description.
        return new OrderedRules<>(catalog.getTtsDescriptionRules(id));
    }

    /**
     * Applies ordered changes to the model's voice selection rules.
     *
     * @param id registered Parler model ID
     * @param patch speech rule changes
     * @return saved rules in priority order
     */
    @PatchMapping(value = "/{id}/tts-description-rules", consumes = PatchOperation.MEDIA_TYPE)
    public OrderedRules<TtsDescriptionRuleSettings> patchTtsDescriptionRules(@PathVariable final Long id,
            @RequestBody final List<PatchOperation> patch) {
        // Array moves change rule priority within this model only.
        return new OrderedRules<>(catalog.patchTtsDescriptionRules(id,
                rules -> applyRulePatches(patch, rules, TtsDescriptionRuleSettings.class)));
    }

}

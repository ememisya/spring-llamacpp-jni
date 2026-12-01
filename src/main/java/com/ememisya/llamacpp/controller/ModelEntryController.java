package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.ememisya.llamacpp.service.ModelCatalogService;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** REST endpoints for registering, configuring and selecting local models. */
@RestController
@RequestMapping("/v1/model-entries")
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"})
public class ModelEntryController {

    /** Model catalog. */
    private final ModelCatalogService catalog;

    /** Optional native backend. */
    private final Optional<LlamaCppService> llama;

    /**
     * Creates the model configuration controller.
     *
     * @param catalog model catalog
     * @param llama optional native backend
     */
    public ModelEntryController(final ModelCatalogService catalog, final Optional<LlamaCppService> llama) {
        this.catalog = catalog;
        this.llama = llama;
    }

    /** @return all registered models */
    @GetMapping
    public List<ModelEntry> getModelEntries() {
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
        return catalog.save(null, request);
    }

    /**
     * Updates a registered model.
     *
     * @param id model entry ID
     * @param request model entry settings
     * @return updated model entry
     */
    @PutMapping("/{id}")
    public ModelEntry putModelEntry(@PathVariable final Long id, @RequestBody final ModelEntryRequest request) {
        return catalog.save(id, request);
    }

    /**
     * Removes a model registration from the catalog.
     *
     * @param id model entry ID
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteModelEntry(@PathVariable final Long id) {
        llama.ifPresentOrElse(backend -> backend.deleteModel(id), () -> catalog.delete(id));
    }

    /** @return the selected model for each feature slot */
    @GetMapping("/feature-slots")
    public FeatureSlots getFeatureSlots() {
        return catalog.getFeatureSlots();
    }

    /**
     * Saves which catalog entries should run during speech generation.
     *
     * @param selection model ID for each stage
     * @return saved assignments
     */
    @PutMapping("/feature-slots")
    public FeatureSlots putFeatureSlots(@RequestBody final FeatureSlotsRequest selection) {
        return catalog.saveFeatureSlots(selection);
    }

    /** @return model ID to select when opening the chat UI */
    @GetMapping("/selection")
    public ModelSelection selection() {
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
    public void load(@PathVariable final Long id) {
        llama.orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Inference is disabled")).selectModel(id);
    }

    /**
     * Returns the defaults for the requested model.
     *
     * @param id model entry ID
     * @return generation defaults
     */
    @GetMapping("/{id}/chat-params")
    public ChatParams getChatParams(@PathVariable final Long id) {
        return catalog.getDefaults(id);
    }

    /**
     * Saves updated defaults for a model.
     *
     * @param id model entry ID
     * @param params generation settings
     * @return saved defaults
     */
    @PutMapping("/{id}/chat-params")
    public ChatParams putChatParams(@PathVariable final Long id, @RequestBody final ChatParams params) {
        return catalog.saveDefaults(id, params);
    }

    /**
     * Selection used for chat requests without an explicit model.
     *
     * @param modelEntryId selected model, or null if the catalog is empty
     */
    public record ModelSelection(Long modelEntryId) {
    }
}

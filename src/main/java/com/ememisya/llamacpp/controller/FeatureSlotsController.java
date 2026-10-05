package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.model.patch.PatchOperation;
import com.ememisya.llamacpp.service.ModelCatalogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.util.List;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Resource for the working speech feature assignments. */
@RestController
@RequestMapping("/v1/feature-slots")
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"})
public class FeatureSlotsController extends AbstractPatchController {

    /** Working catalog and feature assignments. */
    private final ModelCatalogService catalog;

    /** @param catalog model catalog
     * @param json HTTP JSON mapper
     * @param validator patch result validator */
    public FeatureSlotsController(final ModelCatalogService catalog, final ObjectMapper json, final Validator validator) {
        super(json, validator);
        this.catalog = catalog;
    }

    /** @return the model selected for each feature */
    @GetMapping
    public FeatureSlots getFeatureSlots() {
        return catalog.getFeatureSlots();
    }

    /** @param patch feature assignment changes
     * @return updated assignments */
    @PatchMapping(consumes = PatchOperation.MEDIA_TYPE)
    public synchronized FeatureSlots patchFeatureSlots(@RequestBody final List<PatchOperation> patch) {
        return catalog.patchFeatureSlots(slots -> applyPatches(patch, slots, FeatureSlotsRequest.class));
    }
}

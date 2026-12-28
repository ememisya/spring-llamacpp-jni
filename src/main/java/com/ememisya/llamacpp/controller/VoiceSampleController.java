package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.domain.VoiceSample;
import com.ememisya.llamacpp.model.VoiceSampleUpload;
import com.ememisya.llamacpp.service.ModelCatalogService;
import java.util.Base64;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Reference recordings owned by individual speech registrations. */
@RestController
@RequestMapping("/v1/model-entries/{id}/voice-sample")
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"})
public class VoiceSampleController {

    /** Working registrations. */
    private final ModelCatalogService catalog;

    /** @param catalog model catalog */
    public VoiceSampleController(final ModelCatalogService catalog) {
        this.catalog = catalog;
    }

    /**
     * @param id working registration ID
     * @return recording metadata, or an empty body for the model's default voice
     */
    @GetMapping
    public VoiceSample getVoiceSample(@PathVariable final Long id) {
        return catalog.voiceSample(id);
    }

    /**
     * @param id working registration ID
     * @param upload original recording and display name
     * @return saved recording metadata
     */
    @PutMapping
    public VoiceSample putVoiceSample(@PathVariable final Long id, @RequestBody final VoiceSampleUpload upload) {
        if (upload.audio() == null || upload.audio().length() > (VoiceSample.MAX_BYTES + 2) / 3 * 4) {
            throw new IllegalArgumentException("Select a WAV or MP3 file of up to 10 MiB");
        }
        return catalog.replaceVoiceSample(id, new VoiceSample(upload.name(), Base64.getDecoder().decode(upload.audio())));
    }

    /**
     * @param id working registration ID
     * @return original base64 audio for playback
     */
    @GetMapping(value = "/audio", produces = "text/plain")
    public String getVoiceAudio(@PathVariable final Long id) {
        final VoiceSample sample = catalog.voiceSample(id);
        if (sample == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No recording for this model");
        }
        return Base64.getEncoder().encodeToString(sample.audio());
    }

    /** @param id working registration ID */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVoiceSample(@PathVariable final Long id) {
        catalog.replaceVoiceSample(id, null);
    }
}

package com.ememisya.llamacpp.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Standalone image generation request.
 * @param prompt scene description
 * @param negativePrompt optional exclusions for base models
 * @param references ordered base64 PNG or JPEG images
 * @param imageToImage use a single attachment as the starting image instead of a reference
 */
public record ImageRequest(String prompt,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable String negativePrompt,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<String> references,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean imageToImage) {

    /** Bound the request before scheduling inference. */
    public ImageRequest {
        if (prompt == null || prompt.isBlank() || prompt.length() > 65536) {
            throw new IllegalArgumentException("Supply an image prompt of at most 65536 characters");
        }
        prompt = prompt.strip();
        if (negativePrompt != null) {
            if (negativePrompt.length() > 65536) {
                throw new IllegalArgumentException("Negative prompts must not exceed 65536 characters");
            }
            negativePrompt = negativePrompt.isBlank() ? null : negativePrompt.strip();
        }
        if (references != null && (references.size() > 10 || references.stream().anyMatch(value -> value == null || value.isBlank())
                || references.stream().mapToLong(String::length).sum() > 4000000)) {
            throw new IllegalArgumentException("Supply up to 10 valid image references (3 MB combined)");
        }
        references = references == null ? List.of() : List.copyOf(references);
        if (imageToImage && references.size() != 1) {
            throw new IllegalArgumentException("Image-to-image requires exactly one initial image");
        }
    }
}

package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Lob;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * Image settings captured when the prompt was submitted, independent of later catalog edits.
 *
 * @param prompt original image description
 * @param negativePrompt optional exclusions used for classifier-free guidance
 * @param modelId transformer registration at generation time
 * @param model transformer display name
 * @param purpose transformer family
 * @param params generation settings, when available
 * @param imageToImage whether the attachment initialized the output grid
 */
@Embeddable
public record ImageDetails(@Lob String prompt,
        @Lob @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable String negativePrompt,
        @Column(name = "image_model_id") @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Long modelId,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String model,
        @JdbcTypeCode(SqlTypes.VARCHAR) @Enumerated(EnumType.STRING) @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ModelPurpose purpose,
        @Embedded @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable FluxParams params,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean imageToImage) {
}

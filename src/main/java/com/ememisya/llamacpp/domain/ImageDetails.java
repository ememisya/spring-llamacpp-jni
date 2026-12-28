package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** Image settings captured when the prompt was submitted, independent of later catalog edits. */
@Entity
@Table(name = "image_details")
@Immutable
public class ImageDetails extends SharedEntity {

    /** Image description after optional expansion. */
    @Lob
    private String prompt;

    /** Original prompt before expansion. */
    @Lob
    private String originalPrompt;

    /** Optional negative prompt. */
    @Lob
    private String negativePrompt;

    /** Transformer registration at generation time. */
    @Column(name = "image_model_id")
    private Long modelId;

    /** Transformer display name. */
    private String model;

    /** Transformer family. */
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Enumerated(EnumType.STRING)
    private ModelPurpose purpose;

    /** Generation settings, when available. */
    @ManyToMany(fetch = FetchType.EAGER, cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "image_details_flux_params", joinColumns = @JoinColumn(name = "image_details_id"),
            inverseJoinColumns = @JoinColumn(name = "flux_params_id"))
    @OrderColumn(name = "profile_order")
    @BatchSize(size = 32)
    private List<FluxParams> profiles = new ArrayList<>();

    /** Whether the attachment initialized the output grid. */
    private Boolean imageToImage;

    /** Constructor for JPA. */
    protected ImageDetails() {
    }

    /**
     * @param prompt final image description
     * @param originalPrompt prompt prior to expansion, if changed
     * @param negativePrompt optional exclusions used for classifier-free guidance
     * @param modelId transformer registration at generation time
     * @param model transformer display name
     * @param purpose transformer family
     * @param params generation settings, when available
     * @param imageToImage whether the attachment initialized the output grid
     */
    @JsonCreator
    public ImageDetails(
            @JsonProperty("prompt") final String prompt,
            @JsonProperty("originalPrompt") final String originalPrompt,
            @JsonProperty("negativePrompt") final String negativePrompt,
            @JsonProperty("modelId") final Long modelId,
            @JsonProperty("model") final String model,
            @JsonProperty("purpose") final ModelPurpose purpose,
            @JsonProperty("params") final FluxParams params,
            @JsonProperty("imageToImage") final Boolean imageToImage) {
        this.prompt = prompt;
        this.originalPrompt = originalPrompt;
        this.negativePrompt = negativePrompt;
        this.modelId = modelId;
        this.model = model;
        this.purpose = purpose;
        if (params != null) {
            profiles.add(params);
        }
        this.imageToImage = imageToImage;
    }

    /** @return final image description */
    @JsonProperty("prompt")
    public String prompt() {
        return prompt;
    }

    /** @return original prompt if expanded */
    @JsonProperty("originalPrompt")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public @Nullable String originalPrompt() {
        return originalPrompt;
    }

    /** @return exclusions for the generation */
    @JsonProperty("negativePrompt")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public @Nullable String negativePrompt() {
        return negativePrompt;
    }

    /** @return transformer registration at generation time */
    @JsonProperty("modelId")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable Long modelId() {
        return modelId;
    }

    /** @return transformer display name */
    @JsonProperty("model")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable String model() {
        return model;
    }

    /** @return transformer family */
    @JsonProperty("purpose")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable ModelPurpose purpose() {
        return purpose;
    }

    /** @return generation settings, when available */
    @JsonProperty("params")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable FluxParams params() {
        return profiles.isEmpty() ? null : profiles.get(0);
    }

    /** @return linked generation profiles in priority order */
    @JsonIgnore
    public List<FluxParams> getFluxProfiles() {
        return profiles;
    }

    /** @return whether the attachment initialized the output grid */
    @JsonProperty("imageToImage")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable Boolean imageToImage() {
        return imageToImage;
    }
}

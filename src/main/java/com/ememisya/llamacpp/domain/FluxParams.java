package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** Generation settings saved with a FLUX registration. */
@Entity
@Table(name = "flux_params")
@Immutable
public class FluxParams extends SharedEntity {

    /** Output width in pixels. */
    @Patchable
    @Column(name = "flux_width")
    private int width;

    /** Output height in pixels. */
    @Patchable
    @Column(name = "flux_height")
    private int height;

    /** Euler integration steps. */
    @Patchable
    @Column(name = "flux_steps")
    private int steps;

    /** Positive time schedule shift. */
    @Patchable
    @Column(name = "flux_shift")
    private float shift;

    /** Embedded dev guidance or FLUX.3 classifier-free guidance. */
    @Patchable
    @Column(name = "flux_guidance_scale")
    private float guidanceScale;

    /** Noise seed, or null to randomize each generation. */
    @Patchable
    @Column(name = "flux_seed")
    private Integer seed;

    /** Maximum number of graph nodes. */
    @Patchable
    @Column(name = "flux_capacity")
    private Integer capacity;

    /** Fraction of noise in the starting image latent. */
    @Patchable
    @Column(name = "flux_strength")
    private Float strength;

    /** Graph size used for a complete guided diffusion step. */
    public static final int DEFAULT_CAPACITY = 32768;

    /** Starting noise level for image-to-image generation. */
    public static final float DEFAULT_STRENGTH = 0.75f;

    /**
     * @param width image width
     * @param height image height
     * @param steps denoising steps
     * @param shift time shift
     * @param guidanceScale model guidance
     * @param seed optional seed
     */
    public FluxParams(final int width, final int height, final int steps, final float shift,
            final float guidanceScale, final Integer seed) {
        this(width, height, steps, shift, guidanceScale, seed, DEFAULT_CAPACITY, DEFAULT_STRENGTH);
    }

    /**
     * @param purpose registered transformer
     * @return generation defaults appropriate for the architecture
     */
    public static FluxParams defaults(final ModelPurpose purpose) {
        return switch (purpose) {
            case FLUX_1 -> new FluxParams(512, 512, 28, 1.8f, 3.5f, null);
            case FLUX_2 -> new FluxParams(512, 512, 28, 6.5f, 4.0f, null);
            case FLUX_2_KLEIN -> new FluxParams(512, 512, 4, 6.5f, 1.0f, null);
            case FLUX_2_KLEIN_BASE -> new FluxParams(512, 512, 50, 6.5f, 4.0f, null);
            case FLUX_3_KLEIN_BASE -> new FluxParams(512, 512, 50, 16.0f, 4.0f, null);
            default -> new FluxParams(512, 512, 16, 16.0f, 1.0f, null);
        };
    }

    /** Check both incoming settings and rows loaded for inference. */
    @PostLoad
    private void validate() {
        if (capacity < DEFAULT_CAPACITY || capacity > 262144) {
            throw new IllegalArgumentException("Graph capacity must be between 32768 and 262144 nodes");
        }
        if (!Float.isFinite(strength) || strength <= 0 || strength > 1) {
            throw new IllegalArgumentException("Image strength must be greater than zero and at most one");
        }
        if (width < 64 || width > 1024 || height < 64 || height > 1024 || width % 16 != 0 || height % 16 != 0
                || steps < 1 || steps > 100) {
            throw new IllegalArgumentException("Image dimensions must be multiples of 16 from 64 to 1024 and steps from 1 to 100");
        }
        if (!Float.isFinite(guidanceScale) || guidanceScale < 0) {
            throw new IllegalArgumentException("Guidance scale must be a non-negative number");
        }
        if (!Float.isFinite(shift) || shift <= 0) {
            throw new IllegalArgumentException("FLUX schedule shift must be a positive number");
        }
    }

    /** Constructor for JPA. */
    protected FluxParams() {
    }

    /**
     * @param width output width in pixels
     * @param height output height in pixels
     * @param steps Euler integration steps
     * @param shift positive time schedule shift
     * @param guidanceScale embedded dev guidance or FLUX.3 classifier-free guidance
     * @param seed noise seed, or null to randomize each generation
     * @param capacity maximum number of graph nodes
     * @param strength fraction of noise in the starting image latent
     */
    @JsonCreator
    public FluxParams(
            @JsonProperty("width") final int width,
            @JsonProperty("height") final int height,
            @JsonProperty("steps") final int steps,
            @JsonProperty("shift") final float shift,
            @JsonProperty("guidanceScale") final float guidanceScale,
            @JsonProperty("seed") final Integer seed,
            @JsonProperty("capacity") final Integer capacity,
            @JsonProperty("strength") final Float strength) {
        this.width = width;
        this.height = height;
        this.steps = steps;
        this.shift = shift;
        this.guidanceScale = guidanceScale;
        this.seed = seed;
        this.capacity = capacity == null ? DEFAULT_CAPACITY : capacity;
        this.strength = strength == null ? DEFAULT_STRENGTH : strength;
        validate();
    }

    /** @return output width in pixels */
    @JsonProperty("width")
    public int width() {
        return width;
    }

    /** @return output height in pixels */
    @JsonProperty("height")
    public int height() {
        return height;
    }

    /** @return Euler integration steps */
    @JsonProperty("steps")
    public int steps() {
        return steps;
    }

    /** @return positive time schedule shift */
    @JsonProperty("shift")
    public float shift() {
        return shift;
    }

    /** @return embedded dev guidance or FLUX.3 classifier-free guidance */
    @JsonProperty("guidanceScale")
    public float guidanceScale() {
        return guidanceScale;
    }

    /** @return noise seed, or null to randomize each generation */
    @JsonProperty("seed")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public @Nullable Integer seed() {
        return seed;
    }

    /** @return maximum number of graph nodes */
    @JsonProperty("capacity")
    public Integer capacity() {
        return capacity;
    }

    /** @return fraction of noise in the starting image latent */
    @JsonProperty("strength")
    public Float strength() {
        return strength;
    }
}

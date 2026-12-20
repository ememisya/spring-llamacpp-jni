package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.jspecify.annotations.Nullable;

/**
 * Generation settings saved with a FLUX registration.
 *
 * @param width output width in pixels
 * @param height output height in pixels
 * @param steps Euler integration steps
 * @param shift positive time schedule shift
 * @param guidanceScale embedded dev guidance or FLUX.3 classifier-free guidance
 * @param capacity maximum number of graph nodes
 * @param strength fraction of noise in the starting image latent
 * @param seed noise seed, or null to randomize each generation
 */
@Embeddable
public record FluxParams(@Patchable @Column(name = "flux_width") int width,
        @Patchable @Column(name = "flux_height") int height, @Patchable @Column(name = "flux_steps") int steps,
        @Patchable @Column(name = "flux_shift") float shift,
        @Patchable @Column(name = "flux_guidance_scale") float guidanceScale,
        @Patchable @Column(name = "flux_seed") @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Integer seed,
        @Patchable @Column(name = "flux_capacity") Integer capacity,
        @Patchable @Column(name = "flux_strength") Float strength) {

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

    /** Defaults for a new image model. */
    public static final FluxParams DEFAULTS = new FluxParams(512, 512, 16, 16.0f, 1.0f, null);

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
            default -> DEFAULTS;
        };
    }

    /** Enforce the patch grid and supported schedule before allocating native buffers. */
    public FluxParams {
        capacity = capacity == null ? DEFAULT_CAPACITY : capacity;
        strength = strength == null ? DEFAULT_STRENGTH : strength;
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
}

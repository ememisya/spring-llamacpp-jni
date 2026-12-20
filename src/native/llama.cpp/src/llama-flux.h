#pragma once

#include "llama-diffusion.h"

// Geometry shared by the image graphs and their callers.
namespace llama_flux {
inline constexpr int patch_size = 16;
inline constexpr int clip_dim = 768;
inline constexpr int t5_dim = 4096;
inline constexpr int dev1_latent_dim = 64;
inline constexpr int latent_dim = 128;
inline constexpr int time_dim = 256;
inline constexpr int time_count = 3;
// FLUX.1 and FLUX.2 distinguish references on a leading time axis.
// Without references that coordinate is zero and needs no rotation.
inline constexpr bool has_reference_axis(int version, bool references) {
    return references && (version == 1 || version == 2);
}
inline constexpr int position_axes(int version, bool references) {
    return (version == 1 ? 2 : 3) + has_reference_axis(version, references);
}
inline constexpr int reference_time_stride = 10;
inline constexpr int max_tokens = 4096;
inline constexpr int mistral_depth = 30;
inline constexpr int mistral_dim = 5120;
inline constexpr int mistral_stride = 10;
inline constexpr int mistral_features = mistral_dim * (mistral_depth / mistral_stride);
inline constexpr int klein_depth = 27;
inline constexpr int klein_stride = 9;
inline constexpr int klein_4b_features = 2560 * (klein_depth / klein_stride);
inline constexpr int klein_9b_features = 4096 * (klein_depth / klein_stride);
inline constexpr int encoder_dim = 2560;
inline constexpr int encoder_depth = 32;
inline constexpr int feature_stride = 4;
inline constexpr int text_dim = encoder_dim * (encoder_depth / feature_stride);
}

struct llama_flux_inputs {
    ggml_tensor * references = nullptr; // clean reference tokens, separate from the denoising grid
    ggml_tensor * pooled = nullptr;     // FLUX.1 CLIP-L pooler output
    llama_diffusion_adapter * adapter = nullptr;
};

// Read the transformer header before choosing the encoder and allocating any weights.
struct llama_flux_info {
    int version;
    int text_dim;
    bool embedded_guidance;
    bool flow_map;
};

LLAMA_API llama_flux_info llama_flux_inspect(const char * path);
LLAMA_API int llama_flux_version(const llama_model * model);

// Plan resident layers with a metadata-only pass. An empty prompt for CFG
// and reference patches both change the peak workspace.
LLAMA_API int llama_flux_fit_layers(const char * path, ggml_backend_dev_t device, int patches,
        int tokens, int references, int uncond_tokens, llama_diffusion_adapter * adapter,
        size_t capacity = llama_diffusion_context::default_capacity);

// C++ graph builders. Inputs and returned tensors live in the caller's ggml context.
// The model must stay resident until the graph finishes.
LLAMA_API ggml_tensor * llama_flux_encode(const llama_model * model, llama_diffusion_context & ctx,
        ggml_tensor * tokens, ggml_tensor * positions, ggml_tensor * mask);

// FLUX.1 uses 64 latent channels, FLUX.2 and FLUX.3 use 128.
// Times are [256, 3] (current, guidance or zero, target). Positions are
// [optional reference time, row, column, optional sequence] in image, reference, text order.
LLAMA_API ggml_tensor * llama_flux_velocity(const llama_model * model, llama_diffusion_context & ctx,
        ggml_tensor * latents, ggml_tensor * text, ggml_tensor * times, ggml_tensor * positions,
        const llama_flux_inputs & extra = {});

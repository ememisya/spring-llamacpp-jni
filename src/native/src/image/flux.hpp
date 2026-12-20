#pragma once

#include <functional>
#include "llama_jni_internal.hpp"
#include "llama-diffusion.h"

namespace flux {

inline constexpr int max_references = 10;
inline constexpr int klein_max_references = 4;
inline constexpr int reference_pixels = 512 * 512;
inline constexpr int initial_pixels = 1024 * 1024;


// Each stage owns its graph and workspace. Release them before loading the
// next set of weights so the three models do not have to fit together.
struct Graph : llama_diffusion_context {
    using llama_diffusion_context::llama_diffusion_context;
    llama_model_tensor_buft_override overrides[3] = {};
    std::string active_blocks;
};

// Retry a failed GPU stage once, after destroying its tensors and scheduler.
// Input, file and cancellation errors propagate without a retry.
template<typename Stage>
auto preferred_backend(size_t capacity, const InferenceCheckpoint & checkpoint, Stage stage) {
    bool accelerated = true;
    try {
        Graph graph(true, capacity);
        accelerated = graph.gpu != nullptr;
        return stage(graph);
    } catch (const std::bad_alloc &) {
        if (!accelerated) throw;
    } catch (const llama_diffusion_backend_error &) {
        if (!accelerated) throw;
    }
    checkpoint();
    ggml_log_callback logger;
    void * data;
    ggml_log_get(&logger, &data);
    if (logger) logger(GGML_LOG_LEVEL_WARN, "FLUX GPU stage failed, retrying on CPU\n", data);
    Graph cpu(false, capacity);
    return stage(cpu);
}

std::vector<int32_t> decode(Graph & graph, const std::string & path, const std::vector<float> & latents,
        int width, int height, int version, const InferenceCheckpoint & checkpoint);

struct Reference {
    int width, height;
    std::vector<int32_t> pixels;
};

std::vector<float> encode_reference(Graph & graph, const std::string & path, const Reference & ref, int version,
        const InferenceCheckpoint & checkpoint);
std::vector<float> encode_clip(Graph & graph, const std::string & path, const std::vector<int32_t> & tokens,
        const InferenceCheckpoint & checkpoint);

struct Settings {
    int width, height, steps;
    float shift;
    int token_limit;
    uint32_t seed;
    int version = 3;
    float guidance = 1;
    std::string adapter;
    float adapter_weight = 1;
    std::string clip;
    std::vector<int32_t> clip_tokens;
    std::vector<Reference> references;
    std::string t5_tokenizer;
    std::string negative_prompt;
    size_t capacity = llama_diffusion_context::default_capacity;
    bool image_to_image = false;
    float strength = 0.75f;
    std::function<void(int)> on_step;
};

// Axis-major position IDs for the transformer, in latent, reference and text order.
std::vector<int32_t> position_ids(const Settings & settings, int ref_count, int tokens);

using Model = std::unique_ptr<llama_model, decltype(&llama_model_free)>;
Model load_t5_safetensors(const std::string & path, const std::string & tokenizer,
        int layers, Graph & graph, const InferenceCheckpoint & checkpoint);
int auto_layers(const std::string & path, ggml_backend_dev_t device);

struct Offload {
    int encoder_layers;
    int model_layers;
};

std::vector<int32_t> generate(const std::string & encoder, const std::string & model, const std::string & vae,
        const std::string & prompt, const Settings & settings, Offload offload,
        const InferenceCheckpoint & checkpoint);

} // namespace flux

#pragma once

#include "flux.hpp"
#include "llama-flux.h"
#include "util/weights.hpp"
#include <map>

namespace flux {
// A full checkpoint supplies absolute tensor values, including biases and
// normalization scales that never pass through a linear projection.
class CheckpointBlend {
    llama_jni::Weights base, overlay;
    std::map<std::string, std::string> keys;
    float scale;
public:
    CheckpointBlend(const std::string & model, llama_jni::Weights source, float scale);
    bool direct() const;
    void populate(ggml_tensor * dest, const InferenceCheckpoint & checkpoint);
    Model load(Graph & graph, int gpu_layers, const InferenceCheckpoint & checkpoint);
};

class Adapter final : public llama_diffusion_adapter {
    enum class Format { LoRA, LoKr };
    struct Pair {
        Format format;
        ggml_tensor * a = nullptr;
        ggml_tensor * b = nullptr;
        float scale = 0;
        bool used = false;

        const char * type() const { return format == Format::LoKr ? "LoKr" : "LoRA"; }
        int64_t inputs() const { return format == Format::LoKr ? a->ne[0] * b->ne[0] : a->ne[0]; }
        int64_t outputs() const { return format == Format::LoKr ? a->ne[1] * b->ne[1] : b->ne[1]; }
        ggml_tensor * project(ggml_context * ctx, ggml_tensor * input) const;
    };
    std::map<std::string, Pair> pairs;
    ggml_context_ptr weights;
    ggml_backend_buffer_ptr buffer;
public:
    std::unique_ptr<CheckpointBlend> blend;
    Adapter(const std::string & path, float scale, Graph & graph, const InferenceCheckpoint & checkpoint,
            const std::string & model = {});
    ggml_tensor * apply(ggml_context *, ggml_tensor *, ggml_tensor *, ggml_tensor *) override;
    void validate() const;
};

} // namespace flux

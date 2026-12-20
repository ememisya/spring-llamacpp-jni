#pragma once

#include "flux.hpp"
#include "llama-flux.h"
#include <map>

namespace flux {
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
    Adapter(const std::string & path, float scale, Graph & graph, const InferenceCheckpoint & checkpoint);
    ggml_tensor * apply(ggml_context *, ggml_tensor *, ggml_tensor *, ggml_tensor *) override;
    void validate() const;
};

} // namespace flux

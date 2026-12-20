#pragma once

#include "llama.h"
#include "ggml-cpp.h"

#include <vector>
#include <stdexcept>

struct llama_diffusion_backend_error : std::runtime_error {
    using std::runtime_error::runtime_error;
};

struct llm_graph_params;
class llm_graph_result;

// A diffusion step consumes continuous tensors. No token batch, KV cache,
// logits or sampling state needs to be allocated between evaluations.
struct LLAMA_API llama_diffusion_context {
    // Reserve enough nodes for two complete predictions (classifier-free guidance).
    static constexpr size_t default_capacity = 32768;
    static constexpr size_t max_capacity = 262144;
    explicit llama_diffusion_context(bool offload, size_t capacity = default_capacity);
    ~llama_diffusion_context();

    // Rebuild a graph for different token counts while keeping loaded weights.
    void reset();
    ggml_context * get_ctx() const;
    ggml_cgraph  * get_graph() const;
    llm_graph_params graph_params(const llama_model & model, uint32_t n_tokens) const;

    // Collect residual states from a dense decoder without allocating a KV
    // cache or evaluating its output head.
    ggml_tensor * encode_hidden_states(const llama_model & model, ggml_tensor * tokens, ggml_tensor * positions,
            ggml_tensor * mask, int depth, int stride, int rope_mode) const;
    ggml_tensor * input(ggml_type type, int width, int height = 1, int channels = 1);
    size_t workspace_size(ggml_tensor * output, ggml_backend_dev_t device) const;
    void prepare(ggml_tensor * result, bool offload_ops = false);
    void run();
    std::vector<float> read_output() const;

    ggml_backend_ptr cpu, gpu;
    ggml_backend_dev_t devices[2] = {};
    ggml_backend_sched_ptr scheduler;
    ggml_tensor * output = nullptr;

private:
    std::unique_ptr<llm_graph_result> result;
};

// Optional per-request weight update, including adapters targeting a slice
// of a fused projection. The adapter buffers must outlive execution.
struct llama_diffusion_adapter {
    virtual ~llama_diffusion_adapter() = default;
    virtual ggml_tensor * apply(ggml_context *, ggml_tensor * weight, ggml_tensor * input, ggml_tensor * base) = 0;
};

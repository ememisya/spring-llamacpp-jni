#pragma once

#include "weights.hpp"

namespace llama_jni {

using Tensor = ggml_tensor *;

ggml_backend_dev_t preferred_device();

// A caller may share the same devices across graphs with independent workspaces.
struct Backends {
    ggml_backend_ptr cpu, gpu;
    explicit Backends(ggml_backend_dev_t device);
};

class ComputeGraph {
    ggml_context_ptr workspace, persistent;
    ggml_backend_buffer_ptr cache_buffer;
    ggml_backend_t primary;
    ggml_backend_sched_ptr scheduler;
    ggml_cgraph * graph;
protected:
    ggml_context * ctx;
public:
    explicit ComputeGraph(Backends & devices, size_t capacity = 2048);
    ggml_context * context() const { return ctx; }
    Tensor input(int x, int y = 1, ggml_type type = GGML_TYPE_F32);
    Tensor cache(int width, int rows);
    void output(Tensor tensor);
    void allocate();
    bool compute();
};

// Device-resident tensors shared across independent inference graphs.
class GraphWeights {
    ggml_context_ptr tensors;
    ggml_backend_buffer_ptr buffer;
public:
    ggml_backend_dev_t device = nullptr;
    void load(Weights & file, bool offload, const InferenceCheckpoint & checkpoint);
    Tensor get(const std::string & name, int x, int y, int z) const;
};

class WeightedGraph : protected ComputeGraph {
    const GraphWeights & weights;
    InferenceCheckpoint checkpoint;
protected:
    WeightedGraph(Backends & devices, const GraphWeights & weights, const InferenceCheckpoint & checkpoint);
    Tensor weight(const std::string & name, int x, int y = 1, int z = 1);
    Tensor linear(Tensor x, const std::string & name, int width, bool bias = true);
    Tensor norm(Tensor x, const std::string & name, float epsilon);
    void prepare();
    void run();
};

Tensor conv1d(ggml_context * ctx, Tensor x, Tensor kernel, Tensor bias, int stride, int padding, int dilation);

} // namespace llama_jni

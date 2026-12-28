#include "graph.hpp"
#include <array>
#include <thread>

namespace llama_jni {

ggml_backend_dev_t preferred_device() {
    auto gpu = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU);
    return gpu ? gpu : ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU);
}

Backends::Backends(ggml_backend_dev_t device) : cpu(ggml_backend_cpu_init()) {
    if (!cpu) throw std::bad_alloc();
    ggml_backend_cpu_set_n_threads(cpu.get(), std::clamp(std::thread::hardware_concurrency(), 1u, 4u));
    if (device && ggml_backend_dev_type(device) != GGML_BACKEND_DEVICE_TYPE_CPU) {
        gpu.reset(ggml_backend_dev_init(device, nullptr));
    }
}

ComputeGraph::ComputeGraph(Backends & devices, size_t capacity) {
    primary = devices.gpu ? devices.gpu.get() : devices.cpu.get();
    workspace.reset(ggml_init({capacity * ggml_tensor_overhead() + ggml_graph_overhead_custom(capacity, false),
                               nullptr, true}));
    ggml_backend_t backends[] = {devices.gpu.get(), devices.cpu.get()};
    scheduler.reset(ggml_backend_sched_new(backends + (devices.gpu ? 0 : 1), nullptr,
            devices.gpu ? 2 : 1, capacity, false, true));
    if (!workspace || !scheduler) throw std::bad_alloc();
    ctx = workspace.get();
    graph = ggml_new_graph_custom(ctx, capacity, false);
}

Tensor ComputeGraph::input(int x, int y, ggml_type type) {
    auto t = ggml_new_tensor_2d(ctx, type, x, y);
    ggml_set_input(t);
    return t;
}

// A mutable cache must reside on the device performing the in-place writes.
// Scheduler inputs default to host memory and are copied only for reads.
Tensor ComputeGraph::cache(int width, int rows) {
    if (!persistent) {
        persistent.reset(ggml_init({128 * ggml_tensor_overhead(), nullptr, true}));
        if (!persistent) throw std::bad_alloc();
    }
    return ggml_new_tensor_2d(persistent.get(), GGML_TYPE_F32, width, rows);
}

void ComputeGraph::output(Tensor tensor) {
    ggml_set_output(tensor);
    ggml_build_forward_expand(graph, tensor);
}

void ComputeGraph::allocate() {
    if (persistent) {
        cache_buffer.reset(ggml_backend_alloc_ctx_tensors(persistent.get(), primary));
        if (!cache_buffer) throw std::bad_alloc();
        ggml_backend_buffer_clear(cache_buffer.get(), 0);
    }
    if (!ggml_backend_sched_alloc_graph(scheduler.get(), graph)) throw std::bad_alloc();
}

bool ComputeGraph::compute() {
    auto status = ggml_backend_sched_graph_compute(scheduler.get(), graph);
    if (status == GGML_STATUS_ALLOC_FAILED) throw std::bad_alloc();
    return status == GGML_STATUS_SUCCESS;
}

void GraphWeights::load(Weights & file, bool offload, const InferenceCheckpoint & checkpoint) {
    if (file.entries.empty()) throw std::invalid_argument("Missing graph weights");
    tensors.reset(ggml_init({file.entries.size() * ggml_tensor_overhead(), nullptr, true}));
    if (!tensors) throw std::bad_alloc();
    for (const auto & [name, entry] : file.entries) {
        const auto & shape = entry.shape;
        auto type = entry.type;
        if (shape.empty() || shape.size() > GGML_MAX_DIMS ||
                (type != GGML_TYPE_F16 && type != GGML_TYPE_BF16 && type != GGML_TYPE_F32 && type != GGML_TYPE_Q8_0)) {
            throw std::invalid_argument("Unsupported graph weight " + name);
        }
        // Biases and normalization scales use float, matrices keep their GGUF precision.
        if (shape.size() == 1) type = GGML_TYPE_F32;
        std::array<int64_t, GGML_MAX_DIMS> ne;
        std::reverse_copy(shape.begin(), shape.end(), ne.begin());
        ggml_set_name(ggml_new_tensor(tensors.get(), type, shape.size(), ne.data()), name.c_str());
    }
    Backends backends(offload ? preferred_device() : nullptr);
    if (backends.gpu) {
        try {
            buffer = file.upload(tensors.get(), backends.gpu.get(), checkpoint);
            device = ggml_backend_get_device(backends.gpu.get());
            return;
        } catch (const std::bad_alloc &) {
            // A partial device allocation can leave tensor pointers bound to a released buffer.
            tensors.reset();
            return load(file, false, checkpoint);
        }
    }
    buffer = file.upload(tensors.get(), backends.cpu.get(), checkpoint);
}

Tensor GraphWeights::get(const std::string & name, int x, int y, int z) const {
    const auto tensor = ggml_get_tensor(tensors.get(), name.c_str());
    if (!tensor || tensor->ne[0] != x || tensor->ne[1] != y || tensor->ne[2] != z || tensor->ne[3] != 1) {
        throw std::invalid_argument("Missing or incorrectly shaped tensor " + name);
    }
    return tensor;
}

WeightedGraph::WeightedGraph(Backends & devices, const GraphWeights & weights, const InferenceCheckpoint & checkpoint)
        : ComputeGraph(devices), weights(weights), checkpoint(checkpoint) {}

Tensor WeightedGraph::weight(const std::string & name, int x, int y, int z) {
    return weights.get(name, x, y, z);
}

Tensor WeightedGraph::linear(Tensor x, const std::string & name, int width, bool bias) {
    auto y = ggml_mul_mat(ctx, weight(name + ".weight", x->ne[0], width), x);
    return bias ? ggml_add(ctx, y, weight(name + ".bias", width)) : y;
}

Tensor WeightedGraph::norm(Tensor x, const std::string & name, float epsilon) {
    auto scaled = ggml_mul(ctx, ggml_norm(ctx, x, epsilon), weight(name + ".weight", x->ne[0]));
    return ggml_add(ctx, scaled, weight(name + ".bias", x->ne[0]));
}

void WeightedGraph::prepare() {
    allocate();
}

void WeightedGraph::run() {
    if (checkpoint) checkpoint();
    if (!compute()) throw std::runtime_error("ggml graph evaluation failed");
}

/**
 * Builds a 1D convolution from [length, channels-in] to [length-out, channels-out].
 *
 * @param ctx0 graph-building context
 * @param x input tensor with shape [length, channels-in]
 * @param w convolution weights with shape [kernel, channels-in, channels-out]
 * @param b optional output-channel bias
 * @param stride convolution stride
 * @param pad convolution padding
 * @param dilation convolution dilation
 * @return convolution output tensor
 */
ggml_tensor* conv1d(
    ggml_context* ctx0,
    ggml_tensor* x,
    ggml_tensor* w,
    ggml_tensor* b,
    int32_t stride,
    int32_t pad,
    int32_t dilation) {
    ggml_tensor* x3 = ggml_reshape_3d(ctx0, x, x->ne[0], x->ne[1], 1);
    ggml_tensor* y3 = ggml_conv_1d(ctx0, w, x3, stride, pad, dilation);
    ggml_tensor* y2 = ggml_reshape_2d(ctx0, y3, y3->ne[0], y3->ne[1]);
    if (b) {
        ggml_tensor* b2 = ggml_reshape_2d(ctx0, b, 1, b->ne[0]);
        y2 = ggml_add(ctx0, y2, b2);
    }
    return y2;
}

} // namespace llama_jni

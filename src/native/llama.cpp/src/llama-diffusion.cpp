#include "llama-diffusion.h"

#include "llama-graph.h"
#include "llama-model.h"

#include <algorithm>
#include <cmath>
#include <stdexcept>
#include <thread>

llama_diffusion_context::llama_diffusion_context(bool offload, size_t capacity) : cpu(ggml_backend_cpu_init()) {
    // An undersized graph would abort in ggml_build_forward_expand.
    if (capacity < default_capacity || capacity > max_capacity) {
        throw std::invalid_argument("Diffusion graph capacity must be between 32768 and 262144 nodes");
    }
    if (!cpu) throw std::runtime_error("Cannot initialize the ggml CPU backend");
    ggml_backend_cpu_set_n_threads(cpu.get(), std::clamp(std::thread::hardware_concurrency(), 1u, 8u));
    if (offload) {
        auto device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU);
        if (!device) device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU);
        if (device) gpu.reset(ggml_backend_dev_init(device, nullptr));
        if (gpu) devices[0] = device;
    }
    ggml_backend_t backends[] = {gpu.get(), cpu.get()};
    scheduler.reset(ggml_backend_sched_new(backends + (gpu ? 0 : 1), nullptr, gpu ? 2 : 1, capacity, false, true));
    if (!scheduler) throw std::bad_alloc();
    result = std::make_unique<llm_graph_result>(capacity);
}

llama_diffusion_context::~llama_diffusion_context() = default;

void llama_diffusion_context::reset() {
    ggml_backend_sched_reset(scheduler.get());
    result->reset();
    output = nullptr;
}

ggml_context * llama_diffusion_context::get_ctx() const {
    return result->get_ctx();
}

ggml_cgraph * llama_diffusion_context::get_graph() const {
    return result->get_gf();
}

llm_graph_params llama_diffusion_context::graph_params(const llama_model & model, uint32_t n_tokens) const {
    static const llama_adapter_loras no_loras;
    llm_graph_params params{};
    params.arch = model.arch;
    params.hparams = model.hparams;
    params.ubatch.n_tokens = params.ubatch.n_seq_tokens = n_tokens;
    params.ubatch.n_seqs = params.ubatch.n_seqs_unq = 1;
    params.cparams.n_ctx = n_tokens;
    params.cparams.flash_attn = true;
    params.cparams.offload_kqv = gpu != nullptr;
    params.sched = scheduler.get();
    params.backend_cpu = cpu.get();
    params.loras = &no_loras;
    params.res = result.get();
    return params;
}

ggml_tensor * llama_diffusion_context::encode_hidden_states(const llama_model & model, ggml_tensor * tokens,
        ggml_tensor * positions, ggml_tensor * mask, int depth, int stride, int rope_mode) const {
    const auto & hp = model.hparams;
    if (stride <= 0 || depth < stride || depth > int(hp.n_layer()) || !tokens || !positions || !mask || !model.tok_embd) {
        throw std::invalid_argument("Invalid hidden state request");
    }
    auto params = graph_params(model, tokens->ne[0]);
    params.gtype = LLM_GRAPH_TYPE_ENCODER;
    llm_graph_context graph(params);
    auto * ctx = graph.ctx0;
    auto * x = ggml_get_rows(ctx, model.tok_embd, tokens);
    ggml_tensor * features = nullptr;
    for (int il = 0; il < depth; ++il) {
        const auto & layer = model.layers[il];
        if (!layer.attn_norm || !layer.ffn_norm || !layer.wo || !layer.ffn_up || !layer.ffn_gate || !layer.ffn_down ||
                (!layer.wqkv && (!layer.wq || !layer.wk || !layer.wv))) {
            throw std::invalid_argument("Expected dense decoder attention and feed-forward projections");
        }
        auto * input = graph.build_norm(x, layer.attn_norm, nullptr, LLM_NORM_RMS, il);
        auto [q, k, v] = graph.build_qkv(layer, input, graph.n_embd_head_k, graph.n_head, graph.n_head_kv, il);
        auto rotate = [&](ggml_tensor * cur, ggml_tensor * scale) {
            if (scale) cur = graph.build_norm(cur, scale, nullptr, LLM_NORM_RMS, il);
            return ggml_rope_ext(ctx, cur, positions, nullptr, graph.n_rot,
                    rope_mode,
                    hp.n_ctx_train, hp.rope_freq_base_train, 1, 0, 1, 0, 0);
        };
        auto * attn = graph.build_attn_mha(rotate(q, layer.attn_q_norm), rotate(k, layer.attn_k_norm), v,
                nullptr, mask, nullptr, nullptr, 0, 1.0f / sqrtf(graph.n_embd_head_k), il);
        x = ggml_add(ctx, x, graph.build_lora_mm(layer.wo, attn, layer.wo_s));
        input = graph.build_norm(x, layer.ffn_norm, nullptr, LLM_NORM_RMS, il);
        auto * ff = graph.build_ffn(input,
                layer.ffn_up,   layer.ffn_up_b,   layer.ffn_up_s,
                layer.ffn_gate, layer.ffn_gate_b, layer.ffn_gate_s,
                layer.ffn_down, layer.ffn_down_b, layer.ffn_down_s,
                nullptr, LLM_FFN_SILU, LLM_FFN_PAR, il);
        x = ggml_add(ctx, x, ff);
        if ((il + 1) % stride == 0) {
            features = features ? ggml_concat(ctx, features, x, 0) : x;
        }
    }
    return features;
}

ggml_tensor * llama_diffusion_context::input(ggml_type type, int width, int height, int channels) {
    auto t = ggml_new_tensor_3d(get_ctx(), type, width, height, channels);
    ggml_set_input(t);
    // Otherwise ggml places every input on the CPU and copies each view of it
    // (including the per-block position IDs) again on every denoising step.
    if (gpu) ggml_backend_sched_set_tensor_backend(scheduler.get(), t, gpu.get());
    return t;
}

size_t llama_diffusion_context::workspace_size(ggml_tensor * tensor, ggml_backend_dev_t device) const {
    auto * graph = get_graph();
    ggml_set_output(tensor);
    ggml_build_forward_expand(graph, tensor);
    // Measure a single-device graph. The model already owns its weights.
    ggml_gallocr_ptr alloc(ggml_gallocr_new(ggml_backend_dev_buffer_type(device)));
    size_t bytes = 0;
    ggml_gallocr_reserve_n_size(alloc.get(), graph, nullptr, nullptr, &bytes);
    return bytes;
}

void llama_diffusion_context::prepare(ggml_tensor * tensor, bool offload_ops) {
    auto * graph = get_graph();
    output = tensor;
    ggml_set_output(output);
    ggml_build_forward_expand(graph, output);
    // ggml normally leaves short batches on the host. A diffusion graph
    // interleaves single-vector conditioning with large attention blocks.
    // Keep their activations together and let the scheduler stage weights
    // that did not fit in VRAM. Views inherit their source backend.
    if (gpu && offload_ops) {
        for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
            auto * node = ggml_graph_node(graph, i);
            if (!node->view_src && ggml_backend_supports_op(gpu.get(), node)) {
                ggml_backend_sched_set_tensor_backend(scheduler.get(), node, gpu.get());
            }
        }
    }
    if (!ggml_backend_sched_alloc_graph(scheduler.get(), graph)) throw std::bad_alloc();
}

void llama_diffusion_context::run() {
    if (ggml_backend_sched_graph_compute(scheduler.get(), get_graph()) != GGML_STATUS_SUCCESS) {
        throw llama_diffusion_backend_error("Diffusion graph computation failed");
    }
}

std::vector<float> llama_diffusion_context::read_output() const {
    std::vector<float> values(ggml_nelements(output));
    ggml_backend_tensor_get(output, values.data(), 0, ggml_nbytes(output));
    if (!std::all_of(values.begin(), values.end(), [](float v) { return std::isfinite(v); })) {
        throw llama_diffusion_backend_error("Non-finite output from diffusion inference");
    }
    return values;
}

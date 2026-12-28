#include "adapter.hpp"
#include <exception>

namespace flux {
static constexpr size_t max_adapter_bytes = size_t{2} << 30;

static std::string unprefixed(std::string key) {
    for (std::string prefix : {"base_model.model.", "model.diffusion_model.", "diffusion_model.", "transformer."}) {
        if (key.rfind(prefix, 0) == 0) key.erase(0, prefix.size());
    }
    return key;
}

CheckpointBlend::CheckpointBlend(const std::string & model, llama_jni::Weights source, float scale)
        : base(model), overlay(std::move(source)), scale(scale) {
    if (!base.gguf || base.entries.empty()) throw std::invalid_argument("Expected a GGUF transformer");
    if (!std::isfinite(scale)) throw std::invalid_argument("Invalid checkpoint weight");
    // Keep the full dotted suffix: a layer's .weight, .bias and .scale are distinct.
    std::map<std::string, std::string> available;
    for (const auto & entry : overlay.entries) {
        if (!available.emplace(unprefixed(entry.first), entry.first).second) {
            throw std::invalid_argument("Duplicate checkpoint tensor " + entry.first);
        }
    }
    for (const auto & [name, entry] : base.entries) {
        auto found = available.find(unprefixed(name));
        if (found == available.end()) throw std::invalid_argument("Missing checkpoint tensor " + name);
        if (overlay.entries.at(found->second).shape != entry.shape) {
            throw std::invalid_argument("Checkpoint shape mismatch for " + name);
        }
        keys.emplace(name, found->second);
        available.erase(found);
    }
    if (!available.empty()) throw std::invalid_argument("Unmatched checkpoint tensor " + available.begin()->second);
}

bool CheckpointBlend::direct() const {
    // Preserve mmap and plan offload using the checkpoint's own quantization.
    if (scale != 1.f || !overlay.gguf) return false;
    auto architecture = [](const gguf_context * meta) -> const char * {
        const auto key = gguf_find_key(meta, "general.architecture");
        return key >= 0 && gguf_get_kv_type(meta, key) == GGUF_TYPE_STRING ? gguf_get_val_str(meta, key) : nullptr;
    };
    const auto * from = architecture(base.gguf.get());
    const auto * to = architecture(overlay.gguf.get());
    return from && to && std::strcmp(from, to) == 0 &&
            std::all_of(keys.begin(), keys.end(), [](const auto & k) { return k.first == k.second; });
}

void CheckpointBlend::populate(ggml_tensor * dest, const InferenceCheckpoint & checkpoint) {
    const auto it = keys.find(dest->name);
    if (it == keys.end()) throw std::invalid_argument("Missing transformer tensor " + std::string(dest->name));
    base.blend(dest, overlay, it->second, scale, checkpoint);
}

Model CheckpointBlend::load(Graph & graph, int gpu_layers, const InferenceCheckpoint & checkpoint) {
    auto params = llama_model_default_params();
    params.devices = graph.devices;
    params.n_gpu_layers = graph.gpu ? gpu_layers : 0;
    params.no_host = true;
    // llama.cpp catches loader exceptions. Preserve cancellation and tensor
    // diagnostics across the callback boundary.
    struct Loader {
        CheckpointBlend & blend;
        const InferenceCheckpoint & check;
        std::exception_ptr error;
    } loader{*this, checkpoint, {}};
    auto set = [](ggml_tensor * tensor, void * data) {
        auto & state = *static_cast<Loader *>(data);
        try {
            state.blend.populate(tensor, state.check);
        } catch (...) {
            state.error = std::current_exception();
            throw std::runtime_error("FLUX checkpoint loading interrupted");
        }
    };
    Model model(llama_model_init_from_user(base.gguf.get(), set, &loader, params), llama_model_free);
    if (loader.error) std::rethrow_exception(loader.error);
    if (!model) throw std::runtime_error("Failed to load blended FLUX checkpoint");
    return model;
}

static std::string target(std::string key) {
    key = unprefixed(std::move(key));
    if (key.rfind("lora_unet_", 0) == 0) key.erase(0, 10);
    if (key.size() >= 7 && key.compare(key.size()-7, 7, ".weight") == 0) key.resize(key.size()-7);
    std::replace(key.begin(), key.end(), '.', '_');
    return key;
}

Adapter::Adapter(const std::string & path, float scale, Graph & graph, const InferenceCheckpoint & checkpoint,
        const std::string & model) {
    llama_jni::Weights source(path);
    const float default_alpha = source.metadata["adapter.lora.alpha"];
    if (source.entries.empty() || source.entries.size() > 8192) throw std::invalid_argument("Invalid FLUX adapter tensor count");
    weights.reset(ggml_init({source.entries.size() * ggml_tensor_overhead(), nullptr, true}));
    std::map<std::string, float> alphas;
    size_t total = 0;
    for (auto & [name, e] : source.entries) {
        auto pos = name.rfind(".lokr");
        const bool lokr = pos != std::string::npos;
        if (!lokr) pos = name.rfind(".lora");
        if (pos == std::string::npos) {
            if (name.size() > 6 && name.substr(name.size()-6) == ".alpha") {
                std::vector<float> alpha(1);
                if (!e.shape.empty() && e.shape != std::vector<int64_t>{1}) throw std::invalid_argument("Invalid adapter alpha " + name);
                source.load(name, e.shape, alpha);
                alphas[target(name.substr(0, name.size()-6))] = alpha.front();
            }
            continue;
        }
        const auto suffix = name.substr(pos);
        const bool first = lokr ? suffix == ".lokr_w1" :
                suffix == ".lora_a" || suffix == ".lora_A.weight" || suffix == ".lora_down.weight";
        if (lokr && !first && suffix != ".lokr_w2") {
            throw std::invalid_argument("Unsupported LoKr tensor " + name + ". Expected dense .lokr_w1 and .lokr_w2 matrices");
        }
        if (!lokr && !first && suffix != ".lora_b" && suffix != ".lora_B.weight" && suffix != ".lora_up.weight") {
            throw std::invalid_argument("Unsupported LoRA key " + name);
        }
        // ggml elides trailing singleton dimensions, including rank-one down matrices.
        if (first && e.shape.size() == 1) e.shape.insert(e.shape.begin(), 1);
        const auto format = lokr ? Format::LoKr : Format::LoRA;
        auto & p = pairs.emplace(target(name.substr(0, pos)), Pair{format}).first->second;
        if (p.format != format) throw std::invalid_argument("Mixed LoRA and LoKr matrices for " + name);
        auto & t = first ? p.a : p.b;
        if (t || name.size() >= GGML_MAX_NAME || e.shape.size() != 2 || e.shape[0] < 1 || e.shape[1] < 1 ||
                e.shape[0] > 65536 || e.shape[1] > 65536) {
            throw std::invalid_argument("Invalid or duplicate FLUX adapter matrix " + name);
        }
        // Dense LoKr factors can be large. Keep their native precision and
        // bound the actual allocation, including any conversion to F32.
        const auto type = lokr && (e.type == GGML_TYPE_BF16 || e.type == GGML_TYPE_F16) ? e.type : GGML_TYPE_F32;
        t = ggml_new_tensor_2d(weights.get(), type, e.shape[1], e.shape[0]);
        if (ggml_nbytes(t) > max_adapter_bytes - total) throw std::invalid_argument("FLUX adapter exceeds 2 GiB of weights");
        total += ggml_nbytes(t);
        ggml_set_name(t, name.c_str());
    }
    if (pairs.empty()) {
        if (!model.empty()) {
            blend = std::make_unique<CheckpointBlend>(model, std::move(source), scale);
            return;
        }
        throw std::invalid_argument("Expected FLUX LoRA A/B, down/up or LoKr lokr_w1/lokr_w2 pairs. First tensor was " +
                source.entries.begin()->first);
    }
    for (auto & [name, p] : pairs) {
        if (!p.a || !p.b) throw std::invalid_argument(std::string("Incomplete ") + p.type() + " pair for " + name);
        // Dense LoKr has no low-rank decomposition to normalize by alpha/rank.
        p.scale = scale;
        if (p.format == Format::LoRA) {
            if (p.a->ne[1] != p.b->ne[0]) throw std::invalid_argument("LoRA rank mismatch for " + name);
            const float alpha = alphas.count(name) ? alphas.at(name) : default_alpha;
            if (alpha) p.scale *= alpha / p.a->ne[1];
        }
        if (!std::isfinite(p.scale)) throw std::invalid_argument("Invalid adapter scale for " + name);
    }
    buffer = source.upload(weights.get(), graph.gpu ? graph.gpu.get() : graph.cpu.get(), checkpoint);
}

ggml_tensor * Adapter::Pair::project(ggml_context * ctx, ggml_tensor * input) const {
    if (format == Format::LoRA) return ggml_mul_mat(ctx, b, ggml_mul_mat(ctx, a, input));

    // Apply kron(W1, W2) to each token as W1 * X * W2^T, with the
    // inner (W2) index varying fastest. Never expand the full weight.
    const int64_t tokens = ggml_nrows(input);
    if (!ggml_is_contiguous(input)) input = ggml_cont(ctx, input);
    auto * x = ggml_reshape_3d(ctx, input, b->ne[0], a->ne[0], tokens);
    x = ggml_cont_2d(ctx, ggml_transpose(ctx, x), a->ne[0], b->ne[0] * tokens);
    x = ggml_mul_mat(ctx, a, x);
    x = ggml_reshape_3d(ctx, x, a->ne[1], b->ne[0], tokens);
    x = ggml_cont_2d(ctx, ggml_transpose(ctx, x), b->ne[0], a->ne[1] * tokens);
    x = ggml_mul_mat(ctx, b, x);
    return ggml_reshape_4d(ctx, x, outputs(), input->ne[1], input->ne[2], input->ne[3]);
}

ggml_tensor * Adapter::apply(ggml_context * ctx, ggml_tensor * w, ggml_tensor * input, ggml_tensor * base) {
    // A Diffusers adapter may separate Q, K and V even when the checkpoint
    // stores them in one matrix. Apply each update only to its output rows.
    auto update = [&](const std::string & name, int64_t offset, int64_t rows) {
        const auto it = pairs.find(name);
        if (it == pairs.end()) return;
        auto & p = it->second;
        if (p.inputs() != w->ne[0] || p.outputs() != rows || offset + rows > w->ne[1]) {
            throw std::invalid_argument(std::string(p.type()) + " dimension mismatch for " + name + ". Expected " +
                    std::to_string(rows) + "x" + std::to_string(w->ne[0]) + ", got " +
                    std::to_string(p.outputs()) + "x" + std::to_string(p.inputs()));
        }
        p.used = true;
        auto delta = ggml_scale(ctx, p.project(ctx, input), p.scale);
        base = rows == w->ne[1] ? ggml_add(ctx, base, delta)
                : ggml_acc(ctx, base, delta, base->nb[1], base->nb[2], base->nb[3], offset * sizeof(float));
    };
    const auto name = target(w->name);
    update(name, 0, w->ne[1]);
    int block, end = 0;
    const bool dual = std::sscanf(name.c_str(), "double_blocks_%d_%n", &block, &end) == 1 && end;
    if (!dual && (std::sscanf(name.c_str(), "single_blocks_%d_%n", &block, &end) != 1 || !end)) {
        if (name == "img_in") update("x_embedder", 0, w->ne[1]);
        if (name == "txt_in") update("context_embedder", 0, w->ne[1]);
        if (name == "final_layer_linear") update("proj_out", 0, w->ne[1]);
        return base;
    }
    const auto prefix = (dual ? "transformer_blocks_" : "single_transformer_blocks_") + std::to_string(block) + "_";
    const auto key = name.substr(end);
    const bool text = key.rfind("txt_", 0) == 0;
    if (key == "linear1" || key == "img_attn_qkv" || key == "txt_attn_qkv") {
        const auto d = w->ne[0];
        int index = 0;
        for (std::string component : {"q", "k", "v"}) {
            auto projection = text ? "attn_add_" + component + "_proj" : "attn_to_" + component;
            update(prefix + projection, index++ * d, d);
        }
        if (key == "linear1") {
            update(prefix + "proj_mlp", 3*d, w->ne[1] - 3*d);
            update(prefix + "attn_to_qkv_mlp_proj", 0, w->ne[1]);
        }
    } else if (key == "linear2") {
        update(prefix + "proj_out", 0, w->ne[1]);
        update(prefix + "attn_to_out", 0, w->ne[1]);
    } else if (!dual && key == "modulation_lin") {
        update(prefix + "norm_linear", 0, w->ne[1]);
    } else if (dual && (key == "img_mod_lin" || key == "txt_mod_lin")) {
        update(prefix + (text ? "norm1_context_linear" : "norm1_linear"), 0, w->ne[1]);
    } else if (key == "img_attn_proj" || key == "txt_attn_proj") {
        update(prefix + (text ? "attn_to_add_out" : "attn_to_out_0"), 0, w->ne[1]);
    } else if (key == "img_mlp_0" || key == "txt_mlp_0") {
        update(prefix + (text ? "ff_context_net_0_proj" : "ff_net_0_proj"), 0, w->ne[1]);
        update(prefix + (text ? "ff_context_linear_in" : "ff_linear_in"), 0, w->ne[1]);
    } else if (key == "img_mlp_2" || key == "txt_mlp_2") {
        update(prefix + (text ? "ff_context_net_2" : "ff_net_2"), 0, w->ne[1]);
        update(prefix + (text ? "ff_context_linear_out" : "ff_linear_out"), 0, w->ne[1]);
    }
    return base;
}

void Adapter::validate() const {
    for (const auto & [name, p] : pairs) {
        if (!p.used) throw std::invalid_argument(std::string("Unmatched FLUX ") + p.type() + " target " + name);
    }
}
} // namespace flux

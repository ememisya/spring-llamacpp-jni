#include "models.h"
#include "llama-flux.h"
#include "llama-cpp.h"

#include <cstring>

namespace flux_key {
constexpr char image_weight[] = "img_in.weight";
constexpr char vector_weight[] = "vector_in.in_layer.weight";
constexpr char prefix[] = "model.diffusion_model.";
constexpr char flow_in[] = "ref_time_in.in_layer.weight";
constexpr char no_tokenizer[] = "none";
} // namespace flux_key

llama_model_flux * llama_model_flux::create(const llama_model_params & params, const gguf_context * metadata) {
    std::string prefix;
    for (int64_t i = 0; metadata && i < gguf_get_n_tensors(metadata); ++i) {
        if (std::strncmp(gguf_get_tensor_name(metadata, i), flux_key::prefix, sizeof(flux_key::prefix) - 1) == 0) {
            prefix = flux_key::prefix;
            break;
        }
    }
    auto find = [&](const char * key) {
        return metadata ? gguf_find_tensor(metadata, (prefix + key).c_str()) : -1;
    };
    const auto image = find(flux_key::image_weight);
    llama_model_flux * model;
    if (image < 0) {
        model = new llama_model_flux_3(params);
        model->flow_map = find(flux_key::flow_in) >= 0;
    } else if (find(flux_key::vector_weight) >= 0) {
        model = new llama_model_flux_1_dev(params);
    } else {
        model = new llama_model_flux_2(params, gguf_get_tensor_ne(metadata, image)[1]);
    }
    model->tensor_prefix = prefix;
    return model;
}

bool llama_model_flux::embedded_guidance() const {
    return config.version == 1 || config.text_dim == llama_flux::mistral_features;
}

llama_flux_info llama_flux_inspect(const char * path) {
    gguf_context_ptr meta(gguf_init_from_file(path, {true, nullptr}));
    if (!meta || gguf_get_n_tensors(meta.get()) == 0) throw std::invalid_argument("Invalid FLUX GGUF");
    const auto params = llama_model_default_params();
    std::unique_ptr<llama_model_flux> model(llama_model_flux::create(params, meta.get()));
    return {model->config.version, model->config.text_dim, model->embedded_guidance(), model->flow_map};
}

llama_model_flux::llama_model_flux(const llama_model_params & params, const geometry & config) :
    llama_model_base(params), config(config), layer_bytes(params.no_alloc ? config.depth : 0) {}

ggml_tensor * llama_model_flux::load_weight(const LLM_TN_IMPL & name, const std::initializer_list<int64_t> & shape, int flags) {
    auto * tensor = create_tensor(name, shape, flags);
    if (tensor && no_alloc()) {
        const size_t bytes = ggml_nbytes(tensor);
        layer_bytes.at(name.bid) += bytes;
        largest_weight = std::max(largest_weight, bytes);
    }
    return tensor;
}

void llama_model_flux::load_hparams(llama_model_loader & loader) {
    // BFL checkpoints omit the language-model metadata used by the base loader.
    const auto & kv = loader.llm_kv;
    auto * meta = loader.metadata;
    gguf_set_val_str(meta, kv(LLM_KV_TOKENIZER_MODEL).c_str(), flux_key::no_tokenizer);
    gguf_set_val_u32(meta, kv(LLM_KV_EMBEDDING_LENGTH).c_str(), config.hidden);
    gguf_set_val_u32(meta, kv(LLM_KV_BLOCK_COUNT).c_str(), config.depth);
    gguf_set_val_u32(meta, kv(LLM_KV_ATTENTION_HEAD_COUNT).c_str(), config.hidden / 128);
    gguf_set_val_u32(meta, kv(LLM_KV_FEED_FORWARD_LENGTH).c_str(), config.feed_forward);
    gguf_set_val_u32(meta, kv(LLM_KV_CONTEXT_LENGTH).c_str(), llama_flux::max_tokens);
    gguf_set_val_bool(meta, kv(LLM_KV_ATTENTION_CAUSAL).c_str(), false);
    llama_model_base::load_hparams(loader);
}

void llama_model_flux::load_arch_hparams(llama_model_loader &) {
    type = config.size;
    hparams.f_norm_eps = hparams.f_norm_rms_eps = 1e-6f;
}

ggml_tensor * llama_model_flux::build_layer_linear(const std::string & path, int in, int out, int layer, int flags) {
    return load_weight(tn(LLM_TENSOR_FLUX_LINEAR, (tensor_prefix + path).c_str(), layer), {in, out}, flags);
}

llama_model_flux::graph::graph(const llama_model_flux & model, const llm_graph_params & params) :
    llm_graph_context(params), config(model.config), positions(params.diffusion.positions), adapter(params.diffusion.adapter) {
    if (!positions) throw std::invalid_argument("FLUX requires latent, position and time inputs");
}

ggml_tensor * llama_model_flux::graph::build_lora_mm(ggml_tensor * w, ggml_tensor * x, ggml_tensor * scale) const {
    auto * y = llm_graph_context::build_lora_mm(w, x, scale);
    return adapter ? adapter->apply(ctx0, w, x, y) : y;
}

ggml_tensor * llama_model_flux::graph::slice(ggml_tensor * x, int part) const {
    return ggml_view_2d(ctx0, x, n_embd, x->ne[1], x->nb[1], part * n_embd * x->nb[0]);
}

ggml_tensor * llama_model_flux::graph::build_modulate(ggml_tensor * x, ggml_tensor * mod, int il, int start) const {
    auto * norm = build_norm(x, nullptr, nullptr, LLM_NORM, il);
    auto * scaled = ggml_mul(ctx0, norm, slice(mod, start + 1));
    return ggml_add(ctx0, ggml_add(ctx0, norm, scaled), slice(mod, start));
}

// Each active axis rotates adjacent pairs with its own frequency sequence.
// Skip the leading time coordinates when all tokens share time zero.
ggml_tensor * llama_model_flux::graph::build_rope(ggml_tensor * x, int offset) const {
    const int axes = positions->ne[1];
    // FLUX.1 splits the head into 16 time, 56 row and 56 column coordinates.
    const int first_dim = config.version == 1 && axes == 3 ? n_embd_head_k - 2 * config.axis_dim : config.axis_dim;
    int offset_dim = n_embd_head_k - first_dim - (axes - 1) * config.axis_dim;
    auto part = [&](int start, int width) {
        return ggml_view_3d(ctx0, x, width, n_head, x->ne[2], x->nb[1], x->nb[2], start * x->nb[0]);
    };
    auto * out = offset_dim ? part(0, offset_dim) : nullptr;
    for (int axis = 0; axis < axes; ++axis) {
        const int width = axis == 0 ? first_dim : config.axis_dim;
        auto * ids = ggml_view_1d(ctx0, positions, x->ne[2], axis * positions->nb[1] + offset * positions->nb[0]);
        const float scale = config.version == 3 && axis < 2 ? 0.5f : 1.0f;
        auto * rotated = ggml_rope_ext(ctx0, part(offset_dim, width), ids, nullptr,
                width, GGML_ROPE_TYPE_NORMAL, hparams.n_ctx_train, config.rope_base, scale, 0, 1, 0, 0);
        out = out ? ggml_concat(ctx0, out, rotated, 0) : rotated;
        offset_dim += width;
    }
    return out;
}

ggml_tensor * llama_model_flux::graph::build_attention(ggml_tensor * q, ggml_tensor * k, ggml_tensor * v, int il) const {
    return build_attn_mha(q, k, v, nullptr, nullptr, nullptr, nullptr, 0, 1.0f / sqrtf(n_embd_head_k), il);
}

int llama_flux_version(const llama_model * model) {
    return model && model->arch == LLM_ARCH_FLUX ? static_cast<const llama_model_flux *>(model)->config.version : 0;
}

ggml_tensor * llama_flux_velocity(const llama_model * model, llama_diffusion_context & context, ggml_tensor * latents,
        ggml_tensor * text, ggml_tensor * times, ggml_tensor * positions, const llama_flux_inputs & extra) {
    const int version = llama_flux_version(model);
    if (!version || model->hparams.vocab_only) throw std::invalid_argument("FLUX weights required");
    const auto & config = static_cast<const llama_model_flux *>(model)->config;
    const auto * refs = extra.references;
    const auto * pooled = extra.pooled;
    if (!latents || !text || !times || !positions ||
            latents->type != GGML_TYPE_F32 || latents->ne[0] != config.latent_dim || !ggml_is_matrix(latents) ||
            text->type != GGML_TYPE_F32 || text->ne[0] != config.text_dim || !ggml_is_matrix(text) ||
            times->type != GGML_TYPE_F32 || times->ne[0] != llama_flux::time_dim || !ggml_is_matrix(times) ||
            times->ne[1] < (version == 3 ? llama_flux::time_count : 2) ||
            positions->type != GGML_TYPE_I32 || !ggml_is_matrix(positions) ||
            positions->ne[1] != llama_flux::position_axes(version, refs != nullptr) ||
            positions->ne[0] != latents->ne[1] + text->ne[1] + (refs ? refs->ne[1] : 0) ||
            (refs && (refs->type != GGML_TYPE_F32 || refs->ne[0] != config.latent_dim || !ggml_is_matrix(refs))) ||
            (version == 1 && (!pooled || pooled->type != GGML_TYPE_F32 || pooled->ne[0] != llama_flux::clip_dim || !ggml_is_vector(pooled)))) {
        throw std::invalid_argument("Invalid FLUX conditioning tensors");
    }
    auto params = context.graph_params(*model, positions->ne[0]);
    params.diffusion = {latents, text, times, positions, extra.references, extra.pooled, extra.adapter};
    auto graph = model->build_arch_graph(params);
    return graph->res->t_embd;
}

// These encoders expose intermediate residual states before the final
// RMSNorm and language head. For text-only Qwen3-VL, all RoPE axes coincide.
ggml_tensor * llama_flux_encode(const llama_model * model, llama_diffusion_context & context, ggml_tensor * tokens,
        ggml_tensor * positions, ggml_tensor * mask) {
    if (!model || !tokens || !positions || !mask || !ggml_is_vector(tokens) ||
            tokens->type != GGML_TYPE_I32 || positions->type != GGML_TYPE_I32 ||
            !ggml_are_same_shape(tokens, positions) || mask->type != GGML_TYPE_F16 ||
            mask->ne[0] != tokens->ne[0] || mask->ne[1] != tokens->ne[0]) {
        throw std::invalid_argument("Invalid FLUX text encoder inputs");
    }
    const auto & hp = model->hparams;
    const bool mistral = (model->arch == LLM_ARCH_MISTRAL3 || model->arch == LLM_ARCH_LLAMA) &&
            hp.n_embd == llama_flux::mistral_dim && hp.n_layer() == 40;
    const bool qwen = model->arch == LLM_ARCH_QWEN3VL && hp.n_embd == llama_flux::encoder_dim &&
            hp.n_layer() == 36 && hp.n_head() == 32 && hp.n_head_kv() == 8;
    const bool klein = model->arch == LLM_ARCH_QWEN3 && (hp.n_embd == 2560 || hp.n_embd == 4096) &&
            hp.n_layer() == 36 && hp.n_head() == 32 && hp.n_head_kv() == 8;
    if ((!mistral && !qwen && !klein) || hp.vocab_only || hp.n_embd_head_k() != 128 || hp.n_embd_head_v() != 128) {
        throw std::invalid_argument("Expected Mistral Small 3.2 24B, Qwen3 4B/8B or Qwen3-VL 4B");
    }
    return context.encode_hidden_states(*model, tokens, positions, mask,
            mistral ? llama_flux::mistral_depth : klein ? llama_flux::klein_depth : llama_flux::encoder_depth,
            mistral ? llama_flux::mistral_stride : klein ? llama_flux::klein_stride : llama_flux::feature_stride,
            mistral ? GGML_ROPE_TYPE_NORMAL : GGML_ROPE_TYPE_NEOX);
}

int llama_flux_fit_layers(const char * path, ggml_backend_dev_t device, int patches,
        int tokens, int references, int uncond_tokens, llama_diffusion_adapter * adapter, size_t capacity) {
    if (!device) return 0;
    if (!path || patches <= 0 || tokens <= 0 || references < 0 || uncond_tokens < 0) {
        throw std::invalid_argument("Invalid FLUX memory planning inputs");
    }
    size_t available, total;
    ggml_backend_dev_memory(device, &available, &total);
    if (!available) return -1;

    // Use the architecture's real layer assignments and tensor types. A
    // double block can be several times larger than a single block.
    llama_diffusion_context measure(false, capacity);
    auto params = llama_model_default_params();
    params.devices = measure.devices;
    params.no_alloc = true;
    params.load_mode = LLAMA_LOAD_MODE_NONE;
    params.use_extra_bufts = false;
    params.n_gpu_layers = 0;
    llama_model_ptr model(llama_model_load_from_file(path, params));
    if (!llama_flux_version(model.get())) throw std::invalid_argument("Expected a FLUX checkpoint");
    const auto & flux = static_cast<const llama_model_flux &>(*model);

    auto input = [&](ggml_type type, int width, int count) {
        auto * t = measure.input(type, width, count);
        ggml_set_output(t);
        return t;
    };
    auto * image = input(GGML_TYPE_F32, flux.config.latent_dim, patches);
    auto * times = input(GGML_TYPE_F32, llama_flux::time_dim, llama_flux::time_count);
    llama_flux_inputs extra;
    extra.adapter = adapter;
    if (flux.config.version == 1) extra.pooled = input(GGML_TYPE_F32, llama_flux::clip_dim, 1);
    if (references) extra.references = input(GGML_TYPE_F32, flux.config.latent_dim, references);
    auto predict = [&](int count) {
        auto * text = input(GGML_TYPE_F32, flux.config.text_dim, count);
        auto * pos = input(GGML_TYPE_I32, patches + references + count,
                llama_flux::position_axes(flux.config.version, references != 0));
        return llama_flux_velocity(model.get(), measure, image, text, times, pos, extra);
    };
    auto * output = predict(tokens);
    if (uncond_tokens) output = ggml_add(measure.get_ctx(), output, predict(uncond_tokens));

    // Leave space for backend scratch buffers and, on partial offload,
    // the largest weight the scheduler will stage from the host.
    constexpr size_t scratch = 512ULL << 20;
    const size_t workspace = measure.workspace_size(output, device);
    if (available <= workspace + scratch) return 0;
    available -= workspace + scratch;
    const auto & layers = flux.layer_bytes;
    if (model->size() <= available) return flux.config.depth + 1;
    if (available <= flux.largest_weight) return 0;
    available -= flux.largest_weight;
    int count = 1; // llama.cpp counts the output layer before repeating layers
    for (auto it = layers.rbegin(); it != layers.rend() && *it <= available; ++it) {
        available -= *it;
        ++count;
    }
    return count;
}

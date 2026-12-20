#include "models.h"
#include "llama-flux.h"

// The two dev checkpoints share the BFL tensor layout. FLUX.1 has
// per-block modulation and GELU. FLUX.2 shares modulation and uses SwiGLU.
namespace flux_dev {
constexpr char image[] = "img_in";
constexpr char text[] = "txt_in";
constexpr char time[] = "time_in";
constexpr char guidance[] = "guidance_in";
constexpr char in_layer[] = ".in_layer";
constexpr char out_layer[] = ".out_layer";
constexpr char final_mod[] = "final_layer.adaLN_modulation.1";
constexpr char final_out[] = "final_layer.linear";
constexpr char q_norm[] = "norm.query_norm";
constexpr char k_norm[] = "norm.key_norm";
constexpr char mlp_in[] = "mlp.0";
constexpr char mlp_out[] = "mlp.2";
constexpr char attn[] = "attn.";
constexpr char proj[] = "attn.proj";
constexpr char qkv[] = "attn.qkv";
constexpr char linear1[] = "linear1";
constexpr char linear2[] = "linear2";
} // namespace flux_dev

llama_model_flux_dev::llama_model_flux_dev(const llama_model_params & params, const geometry & config,
        int n_double, llm_ffn_op_type activation) :
    llama_model_flux(params, config), double_blocks(n_double), single_blocks(config.depth - n_double), activation(activation) {}

std::string llama_model_flux_dev::stream_prefix(int il, bool image) {
    return "double_blocks." + std::to_string(il) + (image ? ".img_" : ".txt_");
}

std::string llama_model_flux_dev::single_prefix(int il) {
    return "single_blocks." + std::to_string(il) + ".";
}

llama_model_flux_dev::projection llama_model_flux_dev::load_projection(
        const std::string & path, int in, int out, int layer) {
    projection p;
    p.weight = build_layer_linear(path, in, out, layer);
    if (config.version == 1) {
        const auto name = tensor_prefix + path;
        p.bias = load_weight(tn(LLM_TENSOR_FLUX_BIAS, name.c_str(), layer), {out}, 0);
    }
    return p;
}

llama_model_flux_dev::embedder llama_model_flux_dev::load_embedder(const std::string & path, int in) {
    const int d = config.hidden;
    return {load_projection(path + flux_dev::in_layer, in, d, 0),
            load_projection(path + flux_dev::out_layer, d, d, 0)};
}

void llama_model_flux_dev::load_arch_tensors(llama_model_loader &) {
    namespace key = flux_dev;
    const int d = config.hidden;
    const int ff = config.feed_forward;
    const int mlp = activation == LLM_FFN_SWIGLU ? 2*ff : ff;
    auto load_norm = [&](const std::string & path, int il) {
        auto scale = [&](const char * suffix) {
            return load_weight(tn(LLM_TENSOR_FLUX_NORM, (tensor_prefix + path + suffix).c_str(), il), {hparams.n_embd_head_k()}, 0);
        };
        return qk_norm{scale(key::q_norm), scale(key::k_norm)};
    };
    image    = load_projection(key::image, config.latent_dim, d, 0);
    text     = load_projection(key::text, config.text_dim, d, 0);
    time     = load_embedder(key::time, llama_flux::time_dim);
    if (embedded_guidance()) guidance = load_embedder(key::guidance, llama_flux::time_dim);

    int il = 0;
    for (auto & b : double_blocks) {
        auto load_stream = [&](stream & s, const std::string & path) {
            s.qkv     = load_projection(path + key::qkv, d, 3*d, il);
            s.norm    = load_norm(path + key::attn, il);
            s.out     = load_projection(path + key::proj, d, d, il);
            s.mlp_in  = load_projection(path + key::mlp_in, d, mlp, il);
            s.mlp_out = load_projection(path + key::mlp_out, ff, d, il);
        };
        load_stream(b.image, stream_prefix(il, true));
        load_stream(b.text, stream_prefix(il, false));
        ++il;
    }
    for (size_t i = 0; i < single_blocks.size(); ++i, ++il) {
        const auto path = single_prefix(i);
        auto & b = single_blocks[i];
        b.linear1 = load_projection(path + key::linear1, d, 3*d + mlp, il);
        b.linear2 = load_projection(path + key::linear2, d + ff, d, il);
        b.norm    = load_norm(path, il);
    }
    final_mod = load_projection(key::final_mod, d, 2*d, il - 1);
    final_out = load_projection(key::final_out, d, config.latent_dim, il - 1);
}

std::unique_ptr<llm_graph_context> llama_model_flux_dev::build_arch_graph(const llm_graph_params & params) const {
    return std::make_unique<graph>(*this, params);
}

ggml_tensor * llama_model_flux_dev::graph::build_projection(const projection & p, ggml_tensor * x) const {
    auto * y = build_lora_mm(p.weight, x);
    return p.bias ? ggml_add(ctx0, y, p.bias) : y;
}

ggml_tensor * llama_model_flux_dev::graph::build_embedding(const embedder & e, ggml_tensor * x, int il) const {
    return build_ffn(x, e.in.weight, e.in.bias, nullptr, nullptr, nullptr, nullptr,
            e.out.weight, e.out.bias, nullptr, nullptr, LLM_FFN_SILU, LLM_FFN_SEQ, il);
}

llm_graph_qkv llama_model_flux_dev::graph::build_heads(ggml_tensor * qkv, const qk_norm & norm, int il) const {
    // Single-stream blocks pack the MLP input after the three attention heads.
    auto heads = [&](int index) {
        return ggml_view_3d(ctx0, qkv, n_embd_head_k, n_head, qkv->ne[1],
                n_embd_head_k * qkv->nb[0], qkv->nb[1], index * n_embd * qkv->nb[0]);
    };
    auto normalize = [&](int index, ggml_tensor * scale) {
        if (scale->type != GGML_TYPE_F32) scale = ggml_cast(ctx0, scale, GGML_TYPE_F32);
        return build_norm(heads(index), scale, nullptr, LLM_NORM_RMS, il);
    };
    return {normalize(0, norm.q), normalize(1, norm.k), heads(2)};
}

ggml_tensor * llama_model_flux_dev::graph::build_joint_attention(llm_graph_qkv heads, int il) const {
    return build_attention(build_rope(heads.q), build_rope(heads.k), heads.v, il);
}

llama_model_flux_dev::graph::graph(const llama_model_flux_dev & model, const llm_graph_params & params) :
    llama_model_flux::graph(model, params) {
    const auto & inputs = params.diffusion;
    auto time_input = [&](int index) {
        return ggml_view_1d(ctx0, inputs.times, llama_flux::time_dim, index * inputs.times->nb[1]);
    };
    auto * vec = build_embedding(model.time, time_input(0), 0);
    if (model.guidance.in.weight) {
        vec = ggml_add(ctx0, vec, build_embedding(model.guidance, time_input(1), 0));
    }
    if (model.pooled.in.weight) {
        vec = ggml_add(ctx0, vec, build_embedding(model.pooled, inputs.pooled, 0));
    }
    vec = ggml_silu(ctx0, vec);
    // Attend to clean reference patches at every step. Only the
    // generated patches receive the velocity update.
    auto * latents = inputs.latents;
    if (inputs.references) latents = ggml_concat(ctx0, latents, inputs.references, 1);
    auto * img = build_projection(model.image, latents);
    auto * txt = build_projection(model.text, inputs.text);
    auto * mi = model.image_mod.weight ? build_projection(model.image_mod, vec) : nullptr;
    auto * mt = model.text_mod.weight ? build_projection(model.text_mod, vec) : nullptr;
    int il = 0;
    for (const auto & b : model.double_blocks) {
        if (b.image.mod.weight) {
            mi = build_projection(b.image.mod, vec);
            mt = build_projection(b.text.mod, vec);
        }
        auto project_heads = [&](const stream & s, ggml_tensor * x, ggml_tensor * mod) {
            return build_heads(build_projection(s.qkv, build_modulate(x, mod, il)), s.norm, il);
        };
        const auto visual = project_heads(b.image, img, mi);
        const auto words  = project_heads(b.text, txt, mt);
        auto * attn = build_joint_attention({ggml_concat(ctx0, visual.q, words.q, 2),
                ggml_concat(ctx0, visual.k, words.k, 2), ggml_concat(ctx0, visual.v, words.v, 2)}, il);

        auto update = [&](const stream & s, ggml_tensor * x, ggml_tensor * mod, int offset) {
            auto * part = ggml_view_2d(ctx0, attn, n_embd, x->ne[1], attn->nb[1], offset * attn->nb[1]);
            x = ggml_add(ctx0, x, ggml_mul(ctx0, build_projection(s.out, part), slice(mod, 2)));
            auto * ff = build_ffn(build_modulate(x, mod, il, 3),
                    s.mlp_in.weight, s.mlp_in.bias, nullptr, nullptr, nullptr, nullptr,
                    s.mlp_out.weight, s.mlp_out.bias, nullptr, nullptr, model.activation, LLM_FFN_SEQ, il);
            return ggml_add(ctx0, x, ggml_mul(ctx0, ff, slice(mod, 5)));
        };
        img = update(b.image, img, mi, 0);
        txt = update(b.text, txt, mt, img->ne[1]);
        ++il;
    }

    auto * x = ggml_concat(ctx0, img, txt, 1);
    auto * mod = model.single_mod.weight ? build_projection(model.single_mod, vec) : nullptr;
    for (const auto & b : model.single_blocks) {
        if (b.mod.weight) mod = build_projection(b.mod, vec);
        auto * all = build_projection(b.linear1, build_modulate(x, mod, il));
        auto * attn = build_joint_attention(build_heads(all, b.norm, il), il);
        auto * ff = ggml_view_2d(ctx0, all, all->ne[0] - 3*n_embd, all->ne[1], all->nb[1], 3*n_embd * all->nb[0]);
        auto * mlp = build_ffn(ggml_cont(ctx0, ff), nullptr, nullptr, nullptr, nullptr, nullptr, nullptr,
                nullptr, nullptr, nullptr, nullptr, model.activation, LLM_FFN_SEQ, il);
        auto * y = build_projection(b.linear2, ggml_concat(ctx0, attn, mlp, 0));
        x = ggml_add(ctx0, x, ggml_mul(ctx0, y, slice(mod, 2)));
        ++il;
    }
    x = ggml_view_2d(ctx0, x, n_embd, inputs.latents->ne[1], x->nb[1], 0);
    res->t_embd = build_projection(model.final_out, build_modulate(x, build_projection(model.final_mod, vec), il - 1));
}

#include "models.h"
#include "llama-flux.h"

// FLUX.3 Image (Klein and Klein Base, with optional reference images).
// Geometry and conditioning follow black-forest-labs/flux-3-image-klein.
namespace flux3 {
using namespace llama_flux;
constexpr int head_dim = 128;
constexpr int heads = 24;
constexpr int hidden = heads * head_dim;
constexpr int ffn_dim = hidden * 3;
constexpr int modulation_dim = hidden * 3;

// Suffixes below the FLUX tensor prefix registered in llama-arch.cpp.
namespace key {
constexpr char time_in[] = "time_in.in_layer";
constexpr char time_out[] = "time_in.out_layer";
constexpr char ref_in[] = "ref_time_in.in_layer";
constexpr char ref_out[] = "ref_time_in.out_layer";
constexpr char final_mod[] = "final_layer.image.adaLN_modulation.1";
constexpr char final_out[] = "final_layer.image.linear";
constexpr char image_in[] = "emb_in.image";
constexpr char text_in[] = "txt_in";
constexpr char early_image[] = "early_stream_modulations.image.lin";
constexpr char early_text[] = "early_stream_modulations.txt.lin";
constexpr char single_image[] = "single_stream_modulations.image.lin";
constexpr char single_text[] = "single_stream_modulations.txt.lin";
constexpr char image_blocks[] = "content_mode_blocks.image";
constexpr char text_blocks[] = "txt_mode_blocks";
constexpr char shared_blocks[] = "single_blocks";
constexpr char cond_in[] = "emb_in.image_cond";
constexpr char early_cond[] = "early_stream_modulations.image_cond.lin";
constexpr char single_cond[] = "single_stream_modulations.image_cond.lin";
constexpr char cond_blocks[] = "content_mode_blocks.image_cond";
constexpr char q[] = "q_proj";
constexpr char k[] = "k_proj";
constexpr char v[] = "v_proj";
constexpr char q_norm[] = "norm.query_norm";
constexpr char k_norm[] = "norm.key_norm";
constexpr char attn_out[] = "attn_out";
constexpr char mlp_in[] = "mlp_in";
constexpr char mlp_out[] = "mlp_out";

static std::string block_prefix(const std::string & group, size_t index) {
    return group + "." + std::to_string(index) + ".";
}
} // namespace key
} // namespace flux3

llama_model_flux_3::llama_model_flux_3(const llama_model_params & params) :
    llama_model_flux(params, {3, LLM_TYPE_5_6B, flux3::hidden, flux3::ffn_dim, 5 + 28,
            llama_flux::latent_dim, llama_flux::text_dim, 32, 10000.0f}) {}

void llama_model_flux_3::load_hparams(llama_model_loader & loader) {
    using namespace flux3;
    auto has_linear = [&](const std::string & path) {
        const auto name = tn(LLM_TENSOR_FLUX_LINEAR, (tensor_prefix + path).c_str()).str();
        return gguf_find_tensor(loader.metadata, name.c_str()) >= 0;
    };
    if (!has_linear(key::block_prefix(key::shared_blocks, shared.size() - 1) + key::q)) {
        throw std::runtime_error("expected a FLUX.3 Image checkpoint");
    }
    llama_model_flux::load_hparams(loader);
}

void llama_model_flux_3::load_arch_tensors(llama_model_loader &) {
    using namespace flux3;
    const int last = hparams.n_layer() - 1;
    auto blocks = [&](auto & dest, const std::string & path, int start, int flags = 0) {
        for (size_t i = 0; i < dest.size(); ++i) {
            const int layer = start + i;
            const auto prefix = key::block_prefix(path, i);
            auto norm = [&](const char * name) {
                return load_weight(tn(LLM_TENSOR_FLUX_NORM, (tensor_prefix + prefix + name).c_str(), layer), {head_dim}, flags);
            };
            dest[i] = {
                build_layer_linear(prefix + key::q, hidden, hidden, layer, flags),
                build_layer_linear(prefix + key::k, hidden, hidden, layer, flags),
                build_layer_linear(prefix + key::v, hidden, hidden, layer, flags),
                norm(key::q_norm), norm(key::k_norm),
                build_layer_linear(prefix + key::attn_out, hidden, hidden, layer, flags),
                build_layer_linear(prefix + key::mlp_in, hidden, 2 * ffn_dim, layer, flags),
                build_layer_linear(prefix + key::mlp_out, ffn_dim, hidden, layer, flags)
            };
        }
    };
    time_in   = build_layer_linear(key::time_in, time_dim, hidden);
    time_out  = build_layer_linear(key::time_out, hidden, hidden);
    if (flow_map) {
        ref_in  = build_layer_linear(key::ref_in, time_dim, hidden);
        ref_out = build_layer_linear(key::ref_out, hidden, hidden);
    }
    final_mod = build_layer_linear(key::final_mod, hidden, 2 * hidden, last);
    final_out = build_layer_linear(key::final_out, hidden, latent_dim, last);
    image.input = build_layer_linear(key::image_in, latent_dim, hidden);
    text.input  = build_layer_linear(key::text_in, text_dim, hidden);
    image.early = build_layer_linear(key::early_image, hidden, modulation_dim);
    text.early  = build_layer_linear(key::early_text, hidden, modulation_dim);
    image.single = build_layer_linear(key::single_image, hidden, modulation_dim);
    text.single  = build_layer_linear(key::single_text, hidden, modulation_dim);
    blocks(image.blocks, key::image_blocks, 0);
    blocks(text.blocks, key::text_blocks, 0);
    blocks(shared, key::shared_blocks, image.blocks.size());

    blocks(condition.blocks, key::cond_blocks, 0);
    condition.input = build_layer_linear(key::cond_in, latent_dim, hidden);
    condition.early = build_layer_linear(key::early_cond, hidden, modulation_dim);
    condition.single = build_layer_linear(key::single_cond, hidden, modulation_dim);
}

std::unique_ptr<llm_graph_context> llama_model_flux_3::build_arch_graph(const llm_graph_params & params) const {
    return std::make_unique<graph>(*this, params);
}

ggml_tensor * llama_model_flux_3::graph::build_block(
        ggml_tensor * x, const block & b, ggml_tensor * mod, int offset, int il) const {
    auto * input = build_modulate(x, mod, il);
    auto project_heads = [&](ggml_tensor * w) {
        return ggml_reshape_3d(ctx0, build_lora_mm(w, input), n_embd_head_k, n_head, x->ne[1]);
    };
    auto qk = [&](ggml_tensor * w, ggml_tensor * scale) {
        auto * norm = build_norm(project_heads(w), ggml_cast(ctx0, scale, GGML_TYPE_F32), nullptr, LLM_NORM_RMS, il);
        return build_rope(norm, offset);
    };
    auto * attn = build_attention(qk(b.q, b.q_norm), qk(b.k, b.k_norm), project_heads(b.v), il);
    auto * mlp = build_ffn(input, b.mlp_in, nullptr, nullptr, nullptr, nullptr, nullptr,
            b.mlp_out, nullptr, nullptr, nullptr, LLM_FFN_SWIGLU, LLM_FFN_SEQ, il);
    auto * sum = ggml_add(ctx0, build_lora_mm(b.out, attn), mlp);
    return ggml_add(ctx0, x, ggml_mul(ctx0, sum, slice(mod, 2)));
}

llama_model_flux_3::graph::graph(const llama_model_flux_3 & model, const llm_graph_params & params) :
    llama_model_flux::graph(model, params) {
    using namespace flux3;
    const auto & inputs = params.diffusion;
    const int patches = inputs.latents->ne[1];
    const int ref_count = inputs.references ? inputs.references->ne[1] : 0;
    auto time = [&](int index, ggml_tensor * in, ggml_tensor * out) {
        auto * t = ggml_view_1d(ctx0, inputs.times, time_dim, index * inputs.times->nb[1]);
        return build_ffn(t, in, nullptr, nullptr, nullptr, nullptr, nullptr, out, nullptr, nullptr,
                nullptr, LLM_FFN_SILU, LLM_FFN_SEQ, 0);
    };
    // Only the distilled flow map embeds the target time. Base predicts a velocity at t.
    auto * ref = model.flow_map ? time(2, model.ref_in, model.ref_out) : nullptr;
    auto vec = [&](int index) {
        auto * current = time(index, model.time_in, model.time_out);
        return ggml_silu(ctx0, ref ? ggml_add(ctx0, current, ref) : current);
    };
    auto * image_vec = vec(0);
    auto * text_vec = vec(1);
    auto early = [&](const stream & stream, ggml_tensor * input, ggml_tensor * v, int offset) {
        auto * x = build_lora_mm(stream.input, input);
        auto * mod = build_lora_mm(stream.early, v);
        int il = 0;
        for (const auto & b : stream.blocks) {
            x = build_block(x, b, mod, offset, il++);
        }
        return x;
    };
    auto broadcast = [&](ggml_tensor * weight, ggml_tensor * v, int count) {
        return ggml_repeat_4d(ctx0, build_lora_mm(weight, v), modulation_dim, count, 1, 1);
    };
    auto * x = early(model.image, inputs.latents, image_vec, 0);
    auto * mod = broadcast(model.image.single, image_vec, patches);
    if (inputs.references) {
        // Clean references and text use the same time and separate early blocks.
        auto * cond = early(model.condition, inputs.references, text_vec, patches);
        x = ggml_concat(ctx0, x, cond, 1);
        mod = ggml_concat(ctx0, mod, broadcast(model.condition.single, text_vec, ref_count), 1);
    }
    auto * words = early(model.text, inputs.text, text_vec, patches + ref_count);
    x = ggml_concat(ctx0, x, words, 1);
    mod = ggml_concat(ctx0, mod, broadcast(model.text.single, text_vec, inputs.text->ne[1]), 1);
    int il = model.image.blocks.size();
    for (const auto & b : model.shared) {
        x = build_block(x, b, mod, 0, il++);
    }
    auto * output = ggml_view_2d(ctx0, x, n_embd, patches, x->nb[1], 0);
    res->t_embd = build_lora_mm(model.final_out, build_modulate(output, build_lora_mm(model.final_mod, image_vec), il - 1));
}

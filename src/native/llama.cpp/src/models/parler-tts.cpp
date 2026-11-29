#include "models.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <stdexcept>
#include <unordered_map>
#include <utility>
#include <vector>

namespace {

struct ExternalCrossEmbeddings {
    std::vector<float> data;
    int32_t n_enc = 0;
    int32_t n_embd = 0;
};

std::mutex g_cross_embd_mutex;
std::unordered_map<const llama_context *, ExternalCrossEmbeddings> g_external_cross_embds;

// Retrieves cached external cross-attention embeddings for a context if available.
bool try_get_external_cross(
        const llama_context * ctx,
        std::vector<float> & out_data,
        int32_t & out_n_enc,
        int32_t & out_n_embd) {
    std::lock_guard<std::mutex> lock(g_cross_embd_mutex);
    if (ctx) {
        auto it = g_external_cross_embds.find(ctx);
        if (it != g_external_cross_embds.end() && !it->second.data.empty() && it->second.n_enc > 0 && it->second.n_embd > 0) {
            out_data = it->second.data;
            out_n_enc = it->second.n_enc;
            out_n_embd = it->second.n_embd;
            return true;
        }
        return false;
    }
    const auto pending = g_external_cross_embds.find(nullptr);
    if (pending != g_external_cross_embds.end() && !pending->second.data.empty() &&
            pending->second.n_enc > 0 && pending->second.n_embd > 0) {
        out_data = pending->second.data;
        out_n_enc = pending->second.n_enc;
        out_n_embd = pending->second.n_embd;
        return true;
    }
    for (const auto & kv : g_external_cross_embds) {
        if (kv.first && !kv.second.data.empty() && kv.second.n_enc > 0 && kv.second.n_embd > 0) {
            out_data = kv.second.data;
            out_n_enc = kv.second.n_enc;
            out_n_embd = kv.second.n_embd;
            return true;
        }
    }
    return false;
}

class parler_audio_tokens_input final : public llm_graph_input_i {
public:
    parler_audio_tokens_input(ggml_tensor * tokens, int64_t n_embd)
        : tokens(tokens), n_embd(n_embd) {}

    void set_input(const llama_ubatch * ubatch) override {
        GGML_ASSERT(ubatch != nullptr && ubatch->token == nullptr && ubatch->embd != nullptr);
        const int64_t n_codebooks = tokens->ne[0];
        GGML_ASSERT(n_embd >= n_codebooks);
        GGML_ASSERT(tokens->ne[1] == ubatch->n_tokens);

        std::vector<int32_t> packed(ggml_nelements(tokens));
        for (uint32_t t = 0; t < ubatch->n_tokens; ++t) {
            for (int64_t cb = 0; cb < n_codebooks; ++cb) {
                packed[t * n_codebooks + cb] = static_cast<int32_t>(ubatch->embd[t * n_embd + cb]);
            }
        }
        ggml_backend_tensor_set(tokens, packed.data(), 0, ggml_nbytes(tokens));
    }

    bool can_reuse(const llm_graph_params & params) override {
        return tokens->ne[1] == params.ubatch.n_tokens;
    }

private:
    ggml_tensor * tokens;
    int64_t n_embd;
};

class parler_external_cross_input final : public llm_graph_input_i {
public:
    parler_external_cross_input(ggml_tensor * embeddings, std::vector<float> data)
        : embeddings(embeddings), data(std::move(data)) {}

    void set_input(const llama_ubatch * ubatch) override {
        GGML_UNUSED(ubatch);
        GGML_ASSERT(embeddings != nullptr);
        GGML_ASSERT(data.size() * sizeof(float) == ggml_nbytes(embeddings));
        ggml_backend_tensor_set(embeddings, data.data(), 0, ggml_nbytes(embeddings));

    }

    bool can_reuse(const llm_graph_params & params) override {
        GGML_UNUSED(params);
        return true;
    }

private:
    ggml_tensor * embeddings;
    std::vector<float> data;
};

} // namespace

extern "C" void parler_tts_set_cross_embeddings(
        const llama_context * ctx,
        const float * embeddings,
        int32_t n_enc,
        int32_t n_embd);

extern "C" void parler_tts_clear_cross_embeddings(const llama_context * ctx);

// Stores or clears external encoder cross-attention embeddings for a context.
extern "C" void parler_tts_set_cross_embeddings(
        const llama_context * ctx,
        const float * embeddings,
        int32_t n_enc,
        int32_t n_embd) {


    std::lock_guard<std::mutex> lock(g_cross_embd_mutex);
    if (!embeddings || n_enc <= 0 || n_embd <= 0) {



        g_external_cross_embds.erase(ctx);
        return;
    }
    ExternalCrossEmbeddings entry;
    entry.n_enc = n_enc;
    entry.n_embd = n_embd;
    entry.data.assign(embeddings, embeddings + static_cast<size_t>(n_enc) * static_cast<size_t>(n_embd));
    g_external_cross_embds[ctx] = std::move(entry);




}

// Removes cached cross-attention embeddings for a context.
extern "C" void parler_tts_clear_cross_embeddings(const llama_context * ctx) {
    std::lock_guard<std::mutex> lock(g_cross_embd_mutex);
    g_external_cross_embds.erase(ctx);
}

// Loads architecture hyperparameters from the model loader.
void llama_model_parler_tts::load_arch_hparams(llama_model_loader & ml) {
    ml.get_key(LLM_KV_ATTENTION_LAYERNORM_EPS, hparams.f_norm_eps);
}

// Creates and binds all decoder, cross-attention, and DAC model tensors.
void llama_model_parler_tts::load_arch_tensors(llama_model_loader & ml) {
    LLAMA_LOAD_LOCALS;

    auto read_key = [&ml](const std::string & key, const std::string & legacy, uint32_t & value) {
        return ml.get_key(key, value, false) || ml.get_key(legacy, value, false);
    };
    auto tensor_meta = [&ml](const LLM_TN_IMPL & name) {
        return ml.require_tensor_meta(name.str());
    };
    auto has_tensor = [&ml](const LLM_TN_IMPL & name) {
        return ml.get_tensor_meta(name.str().c_str()) != nullptr;
    };

    const auto first_head = tn(LLM_TENSOR_DEC_LM_HEADS, "head", 0);
    const auto first_codebook = tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_CODEBOOK, "weight", 0);
    const int64_t head_width = tensor_meta(first_head)->ne[1];
    const int64_t audio_width = tensor_meta(first_codebook)->ne[1];
    int n_codebooks = 0;
    while (has_tensor(tn(LLM_TENSOR_DEC_LM_HEADS, "head", n_codebooks))) {
        ++n_codebooks;
    }

    uint32_t declared_heads = n_codebooks;
    uint32_t declared_head_width = head_width;
    uint32_t declared_audio_width = audio_width;
    read_key("parler-tts.decoder.output_heads", "output_heads", declared_heads);
    read_key("parler-tts.decoder.out_vocab_size", "out_vocab_size", declared_head_width);
    read_key("parler-tts.decoder.audio_vocab_size", "audio_vocab_size", declared_audio_width);
    if (n_codebooks > n_embd || head_width > vocab.n_tokens() / n_codebooks ||
            audio_width > head_width || declared_heads != uint32_t(n_codebooks) ||
            declared_head_width != head_width || declared_audio_width != audio_width) {
        throw std::runtime_error("invalid Parler codebook count or vocabulary sizes");
    }
    head_vocab_size = head_width;
    audio_vocab_size = audio_width;
    if (!read_key("audio.bos_token_id", "parler-tts.decoder_start_token_id", audio_bos) ||
            !read_key("audio.eos_token_id", "tokenizer.ggml.padding_token_id", audio_eos) ||
            audio_bos >= head_width || audio_eos >= head_width) {
        throw std::runtime_error("missing or invalid Parler audio BOS/EOS token");
    }
    max_generation = hparams.n_ctx_train;
    read_key("parler-tts.decoder.max_generation", "max_generation", max_generation);

    const auto initial_w = tn(LLM_TENSOR_AUDIO_ENCODER_INITIAL, "weight");
    const auto * initial_meta = tensor_meta(initial_w);
    const int64_t latent_channels = initial_meta->ne[1];
    int64_t channels = initial_meta->ne[2];
    audio_encoder_initial_w = create_tensor(initial_w, {initial_meta->ne[0], latent_channels, channels}, false);
    audio_encoder_initial_b = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_INITIAL, "bias"), {channels}, false);

    for (int b = 1; has_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "weight", b)); ++b) {
        const auto weight = tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "weight", b);
        const auto * meta = tensor_meta(weight);
        const int64_t out_channels = meta->ne[1];
        const std::string suffix = std::to_string(b - 1);
        dac_block block{};
        const std::string stride_key = "dac_layer_stride_" + suffix;
        const std::string padding_key = "dac_layer_padding_" + suffix;
        if (!read_key("dac." + stride_key, stride_key, block.stride) ||
                !read_key("dac." + padding_key, padding_key, block.padding) ||
                block.stride == 0 || meta->ne[0] != block.stride + 2LL * block.padding ||
                block.stride > uint32_t(INT32_MAX / dac_hop_length)) {
            throw std::runtime_error("invalid Parler DAC stride or padding for block " + suffix);
        }
        dac_hop_length *= block.stride;
        block.weight = create_tensor(weight, {meta->ne[0], out_channels, channels}, false);
        block.alpha = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "alpha", b), {1, channels, 1}, false);
        block.bias = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "bias", b), {out_channels}, false);
        channels = out_channels;

        for (int r = 0; has_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "weight", b, r)); ++r) {
            const auto init_w = tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "weight", b, r);
            const auto final_w = tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_FINAL, "weight", b, r);
            block.residuals.push_back({
                create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "alpha", b, r), {1, channels, 1}, false),
                create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "bias", b, r), {channels}, false),
                create_tensor(init_w, {tensor_meta(init_w)->ne[0], channels, channels}, false),
                create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_FINAL, "alpha", b, r), {1, channels, 1}, false),
                create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_FINAL, "bias", b, r), {channels}, false),
                create_tensor(final_w, {tensor_meta(final_w)->ne[0], channels, channels}, false),
            });
        }
        dac_blocks.push_back(std::move(block));
    }
    uint32_t declared_hop = dac_hop_length;
    read_key("dac.up_scaling_factor", "up_scaling_factor", declared_hop);
    if (declared_hop != uint32_t(dac_hop_length)) {
        throw std::runtime_error("Parler DAC upscaling factor disagrees with block strides");
    }

    const auto final_w = tn(LLM_TENSOR_AUDIO_ENCODER_FINAL, "weight");
    audio_encoder_final_alpha = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_FINAL, "alpha"), {1, channels, 1}, false);
    audio_encoder_final_b = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_FINAL, "bias"), {1}, false);
    audio_encoder_final_w = create_tensor(final_w, {tensor_meta(final_w)->ne[0], channels, 1}, false);

    const int skip_optional = TENSOR_NOT_REQUIRED | TENSOR_SKIP;
    for (int i = 0; i < n_codebooks; ++i) {
        const auto weights = tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_CODEBOOK, "weight", i);
        const int64_t code_dim = tensor_meta(weights)->ne[0];
        const auto embedding = tn(LLM_TENSOR_DEC_EMBED_TOKENS, "weight", i);
        const int64_t embedding_rows = tensor_meta(embedding)->ne[1];
        if (embedding_rows < head_width) {
            throw std::runtime_error("Parler codebook embedding has fewer rows than its output head");
        }
        create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_IN_PROJ, "weight", i), {1, latent_channels, code_dim}, skip_optional);
        create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_IN_PROJ, "bias", i), {code_dim}, skip_optional);
        codebooks.push_back({
            create_tensor(weights, {code_dim, audio_width}, false),
            create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_OUT_PROJ, "weight", i), {1, code_dim, latent_channels}, false),
            create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_OUT_PROJ, "bias", i), {latent_channels}, false),
            create_tensor(embedding, {n_embd, embedding_rows}, false),
            create_tensor(tn(LLM_TENSOR_DEC_LM_HEADS, "head", i), {n_embd, head_width}, false),
        });
    }

    const auto text = tn(LLM_TENSOR_DEC_TEXT_ENCODING);
    const auto * text_meta = tensor_meta(text);
    const int64_t cross_width = text_meta->ne[0];
    text_encoding = create_tensor(text, {cross_width, text_meta->ne[1]}, false);

    positional_embed = create_tensor(tn(LLM_TENSOR_DEC_POSITIONAL_EMBED), {n_embd, hparams.n_ctx_train}, false);
    create_tensor(tn(LLM_TENSOR_DEC_EMBED_POSITIONS, "weights"), {n_embd, hparams.n_ctx_train}, false);

    const auto prompts = tn(LLM_TENSOR_DEC_EMBED_PROMPTS);
    const int64_t prompt_rows = tensor_meta(prompts)->ne[1];
    if (prompt_rows < vocab.n_tokens()) {
        throw std::runtime_error("Parler prompt embeddings cannot cover the tokenizer vocabulary");
    }
    tok_embd      = create_tensor(prompts, {n_embd, prompt_rows}, false);
    output_norm   = create_tensor(tn(LLM_TENSOR_DEC_LAYER_NORM, "weight"), {n_embd}, false);
    output_norm_b = create_tensor(tn(LLM_TENSOR_DEC_LAYER_NORM, "bias"), {n_embd}, false);

    wq_cross.resize(n_layer);
    wk_cross.resize(n_layer);
    wv_cross.resize(n_layer);
    wo_cross.resize(n_layer);
    for (int i = 0; i < n_layer; ++i) {
        auto & layer = layers[i];

        layer.attn_norm   = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_NORM, "weight", i), {n_embd}, false);
        layer.attn_norm_b = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_NORM, "bias",   i), {n_embd}, false);

        layer.wq = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_Q,   "weight", i), {n_embd, n_embd},     false);
        layer.wk = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_K,   "weight", i), {n_embd, n_embd_gqa}, false);
        layer.wv = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_V,   "weight", i), {n_embd, n_embd_gqa}, false);
        layer.wo = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_OUT, "weight", i), {n_embd, n_embd},     false);

        wq_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_Q,   "weight", i), {n_embd, n_embd}, false);
        wk_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_K,   "weight", i), {cross_width, n_embd_gqa}, false);
        wv_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_V,   "weight", i), {cross_width, n_embd_gqa}, false);
        wo_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_OUT, "weight", i), {n_embd, n_embd}, false);

        layer.attn_norm_cross = create_tensor(
                tn(LLM_TENSOR_DEC_ENCODER_ATTN_NORM, "weight", i), {n_embd}, false);
        layer.attn_norm_cross_b = create_tensor(
                tn(LLM_TENSOR_DEC_ENCODER_ATTN_NORM, "bias", i), {n_embd}, false);

        layer.ffn_norm   = create_tensor(tn(LLM_TENSOR_DEC_FINAL_LAYER_NORM, "weight", i), {n_embd}, false);
        layer.ffn_norm_b = create_tensor(tn(LLM_TENSOR_DEC_FINAL_LAYER_NORM, "bias",   i), {n_embd}, false);

        // FC1 gives the intermediate width, which can vary across Parler models.
        const auto fc1 = tn(LLM_TENSOR_DEC_FC1, "weight", i);
        const int64_t ffn_dim = ml.require_tensor_meta(fc1.str())->ne[1];
        layer.ffn_up   = create_tensor(fc1, {n_embd, ffn_dim}, false);
        layer.ffn_down = create_tensor(tn(LLM_TENSOR_DEC_FC2, "weight", i), {ffn_dim, n_embd}, false);
    }
}

// Instantiates the Parler-TTS decoder graph for the current batch parameters.
std::unique_ptr<llm_graph_context> llama_model_parler_tts::build_arch_graph(const llm_graph_params & params) const {
    return std::make_unique<graph>(*this, params);
}

// Builds a cross-attention residual block over ffn_inp using cross_embd.
ggml_tensor * llama_model_parler_tts::graph::build_cross_attn_block(
        const llama_model_parler_tts & model,
        ggml_tensor * ffn_inp,
        ggml_tensor * cross_embd,
        int64_t n_embd_head,
        int il) {
    ggml_tensor * cur = build_norm(
            ffn_inp,
            model.layers[il].attn_norm_cross,
            model.layers[il].attn_norm_cross_b,
            LLM_NORM,
            il);

    ggml_tensor * Qcur = build_lora_mm(model.wq_cross[il], cur);
    ggml_tensor * Kcur = build_lora_mm(model.wk_cross[il], cross_embd);
    ggml_tensor * Vcur = build_lora_mm(model.wv_cross[il], cross_embd);

    const int64_t q_tokens = Qcur->ne[1];
    const int64_t k_tokens = Kcur->ne[1];
    const int64_t v_tokens = Vcur->ne[1];

    Qcur = ggml_reshape_3d(ctx0, Qcur, n_embd_head, n_head, q_tokens);
    Kcur = ggml_reshape_3d(ctx0, Kcur, n_embd_head, n_head_kv, k_tokens);
    Vcur = ggml_reshape_3d(ctx0, Vcur, n_embd_head, n_head_kv, v_tokens);

    ggml_tensor * Q_perm = ggml_cont(ctx0, ggml_permute(ctx0, Qcur, 0, 2, 1, 3));
    ggml_tensor * K_perm = ggml_cont(ctx0, ggml_permute(ctx0, Kcur, 0, 2, 1, 3));
    ggml_tensor * V_perm = ggml_cont(ctx0, ggml_permute(ctx0, Vcur, 1, 2, 0, 3));

    ggml_tensor * scores = ggml_scale(ctx0, ggml_mul_mat(ctx0, K_perm, Q_perm), 1.0f / sqrtf(float(n_embd_head)));
    ggml_tensor * probs  = ggml_soft_max(ctx0, scores);

    ggml_tensor * attn_out = ggml_mul_mat(ctx0, V_perm, probs);
    attn_out = ggml_permute(ctx0, attn_out, 0, 2, 1, 3);
    attn_out = ggml_cont_2d(ctx0, attn_out, n_embd_head * n_head, q_tokens);

    ggml_tensor * out = model.wo_cross[il] ? build_lora_mm(model.wo_cross[il], attn_out) : attn_out;
    return ggml_add(ctx0, out, ffn_inp);
}

// Constructs the decoder compute graph for embeddings, self/cross attention, FFN, and codebook heads.
llama_model_parler_tts::graph::graph(const llama_model & model_base, const llm_graph_params & params) : llm_graph_context(params) {
    const auto & model = static_cast<const llama_model_parler_tts &>(model_base);

    const int64_t n_embd_head = hparams.n_embd_head_v();
    const int64_t n_codebooks = model.codebooks.size();
    const int64_t n_tokens_out = ubatch.n_tokens;

    GGML_ASSERT(n_embd_head == hparams.n_embd_head_k());

    ggml_tensor * cur;
    ggml_tensor * inpL;
    ggml_tensor * inp_pos = build_inp_pos();

    if (ubatch.token) {
        inpL = build_inp_embd(model.tok_embd);
    } else {
        ggml_tensor * audio_tokens = ggml_new_tensor_2d(ctx0, GGML_TYPE_I32, n_codebooks, n_tokens_out);
        ggml_set_input(audio_tokens);
        res->add_input(std::make_unique<parler_audio_tokens_input>(audio_tokens, hparams.n_embd_inp()));

        inpL = nullptr;
        for (int i = 0; i < n_codebooks; ++i) {
            ggml_tensor * tok_view = ggml_view_2d(
                ctx0, audio_tokens, 1, n_tokens_out,
                audio_tokens->nb[1], i * sizeof(int32_t));
            ggml_tensor * emb_i = ggml_get_rows(ctx0, model.codebooks[i].embedding, tok_view);
            inpL = (i == 0) ? emb_i : ggml_add(ctx0, inpL, emb_i);
        }
    }

    GGML_ASSERT(model.positional_embed != nullptr);
    inpL = ggml_add(ctx0, inpL, ggml_get_rows(ctx0, model.positional_embed, inp_pos));

    ggml_tensor * inp_out_ids = build_inp_out_ids();

    auto * inp_attn = build_attn_inp_kv();

    std::vector<float> ext_cross_data;
    int32_t ext_n_enc = 0;
    int32_t ext_embd_dim = 0;
    const bool has_ext_cross = try_get_external_cross(nullptr, ext_cross_data, ext_n_enc, ext_embd_dim) &&
        ext_embd_dim == model.wk_cross.front()->ne[0];
    const bool use_default_cross = !has_ext_cross && model.text_encoding != nullptr;

    auto * inp_cross = (has_ext_cross || use_default_cross) ? nullptr : build_attn_inp_cross();
    ggml_tensor * cross_embd = nullptr;
    int64_t n_enc_eff = 0;

    if (has_ext_cross) {
        cross_embd = ggml_new_tensor_2d(ctx0, GGML_TYPE_F32, ext_embd_dim, ext_n_enc);
        ggml_set_input(cross_embd);
        res->add_input(std::make_unique<parler_external_cross_input>(cross_embd, std::move(ext_cross_data)));
        if (model.wk_cross[0] && model.wv_cross[0]) {
            n_enc_eff = ext_n_enc;
        }
    } else if (use_default_cross) {
        cross_embd = model.text_encoding;
        if (model.wk_cross[0] && model.wv_cross[0]) {
            n_enc_eff = cross_embd->ne[1];
        }
    } else if (inp_cross) {
        cross_embd = build_inp_cross_embd();
        if (cross_embd && model.wk_cross[0] && model.wv_cross[0]) {
            const int64_t cross_len = (cross && cross->n_enc > 0) ? cross->n_enc : cross_embd->ne[1];
            const int64_t wk_ne0 = model.wk_cross[0]->ne[0];
            const int64_t wv_ne0 = model.wv_cross[0]->ne[0];
            if (cross_len > 0 && wk_ne0 > 0 && wv_ne0 > 0) {
                n_enc_eff = cross_len;
            }
        }
    }

    for (int il = 0; il < n_layer; ++il) {
        cur = build_norm(inpL, model.layers[il].attn_norm, model.layers[il].attn_norm_b, LLM_NORM, il);
        cb(cur, "attn_norm", il);

        {
            auto [Qcur, Kcur, Vcur] = build_qkv(model.layers[il], cur, n_embd_head, n_head, n_head_kv, il);

            cb(Qcur, "Qcur", il);
            cb(Kcur, "Kcur", il);
            cb(Vcur, "Vcur", il);

            cur = build_attn(
                inp_attn, model.layers[il].wo, nullptr, model.layers[il].wo_s,
                Qcur, Kcur, Vcur, nullptr, nullptr, nullptr,
                1.0f / sqrtf(float(n_embd_head)), il);
        }

        ggml_tensor * ffn_inp = ggml_add(ctx0, cur, inpL);
        cb(ffn_inp, "self_attn_out", il);

        if ((has_ext_cross || use_default_cross) && cross_embd && n_enc_eff > 0 &&
                model.wq_cross[il] && model.wk_cross[il] && model.wv_cross[il]) {
            ffn_inp = build_cross_attn_block(model, ffn_inp, cross_embd, n_embd_head, il);
        } else if (inp_cross && cross_embd && n_enc_eff > 0 && model.wq_cross[il]) {
            cur = build_norm(
                    ffn_inp,
                    model.layers[il].attn_norm_cross,
                    model.layers[il].attn_norm_cross_b,
                    LLM_NORM,
                    il);

            ggml_tensor * Qcur = build_lora_mm(model.wq_cross[il], cur);
            ggml_tensor * Kcur = build_lora_mm(model.wk_cross[il], cross_embd);
            ggml_tensor * Vcur = build_lora_mm(model.wv_cross[il], cross_embd);

            const int64_t q_tokens = Qcur->ne[1];
            const int64_t k_tokens = Kcur->ne[1];
            const int64_t v_tokens = Vcur->ne[1];

            Qcur = ggml_reshape_3d(ctx0, Qcur, n_embd_head, n_head, q_tokens);
            Kcur = ggml_reshape_3d(ctx0, Kcur, n_embd_head, n_head_kv, k_tokens);
            Vcur = ggml_reshape_3d(ctx0, Vcur, n_embd_head, n_head_kv, v_tokens);

            cur = build_attn(
                inp_cross, model.wo_cross[il], nullptr, nullptr,
                Qcur, Kcur, Vcur, nullptr, nullptr, nullptr,
                1.0f / sqrtf(float(n_embd_head)), il);

            ffn_inp = ggml_add(ctx0, cur, ffn_inp);
        }

        {
            cur = build_norm(ffn_inp, model.layers[il].ffn_norm, model.layers[il].ffn_norm_b, LLM_NORM, il);
            cb(cur, "ffn_norm", il);

            cur = build_ffn(cur,
                    model.layers[il].ffn_up,   nullptr, nullptr,
                    nullptr,                   nullptr, nullptr,
                    model.layers[il].ffn_down, nullptr, nullptr,
                    nullptr,
                    LLM_FFN_GELU, LLM_FFN_SEQ, il);
            cb(cur, "ffn_out", il);
        }

        cur = ggml_add(ctx0, cur, ffn_inp);
        inpL = cur;
    }

    if (inp_out_ids) {
        inpL = ggml_get_rows(ctx0, inpL, inp_out_ids);
    }
    cur = build_norm(inpL, model.output_norm, model.output_norm_b, LLM_NORM, -1);
    cb(cur, "result_norm", -1);
    res->t_embd = cur;

    ggml_tensor * logits_out = nullptr;
    for (int i = 0; i < n_codebooks; ++i) {
        ggml_tensor * head_logit = build_lora_mm(model.codebooks[i].head, cur);
        logits_out = (i == 0) ? head_logit : ggml_concat(ctx0, logits_out, head_logit, 0);
    }

    // The context copies one tokenizer-sized logits row per output token.
    const int64_t output_vocab_size = model.vocab.n_tokens();
    GGML_ASSERT(logits_out->ne[1] == n_outputs);
    GGML_ASSERT(output_vocab_size >= logits_out->ne[0]);
    if (output_vocab_size > logits_out->ne[0]) {
        ggml_tensor * padding = ggml_fill(
            ctx0,
            ggml_new_tensor_2d(ctx0, GGML_TYPE_F32, output_vocab_size - logits_out->ne[0], n_outputs),
            0.0f
        );
        logits_out = ggml_concat(ctx0, logits_out, padding, 0);
    }

    cb(logits_out, "result_output", -1);
    res->t_logits = logits_out;
}

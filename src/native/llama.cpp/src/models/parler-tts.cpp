#include "models.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <unordered_map>
#include <utility>
#include <vector>

namespace {

constexpr int32_t kParlerTtsCodebooks = 9;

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
        GGML_ASSERT(n_embd >= kParlerTtsCodebooks);
        GGML_ASSERT(tokens->ne[0] == kParlerTtsCodebooks);
        GGML_ASSERT(tokens->ne[1] == ubatch->n_tokens);

        std::vector<int32_t> packed(static_cast<size_t>(ubatch->n_tokens) * kParlerTtsCodebooks);
        for (uint32_t t = 0; t < ubatch->n_tokens; ++t) {
            for (int32_t cb = 0; cb < kParlerTtsCodebooks; ++cb) {
                packed[static_cast<size_t>(t) * kParlerTtsCodebooks + cb] =
                    static_cast<int32_t>(ubatch->embd[static_cast<size_t>(t) * n_embd + cb]);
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

    const int n_codebooks = 9;
    const int n_decoder_blocks = 4;
    const int n_residual_units = 3;
    const uint32_t ffn_dim = hparams.n_ff(0) > 0 ? hparams.n_ff(0) : 4096;

    wq_cross.resize(n_layer);
    wk_cross.resize(n_layer);
    wv_cross.resize(n_layer);
    wo_cross.resize(n_layer);

    // Use the tensor's GGUF shape: Parler variants use different text encoding lengths.
    const auto text_encoding_name = tn(LLM_TENSOR_DEC_TEXT_ENCODING).str();
    const auto * text_encoding_meta = ml.require_tensor_meta(text_encoding_name);
    text_encoding = create_tensor(
            tn(LLM_TENSOR_DEC_TEXT_ENCODING), {n_embd, text_encoding_meta->ne[1]}, true);

    audio_encoder_initial_w = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_INITIAL, "weight"), {7, 1024, 1536}, false);
    audio_encoder_initial_b = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_INITIAL, "bias"),   {1536},       false);


    const int64_t kernel_dims[4] = {16, 16, 8, 4};

    for (int b = 1; b <= n_decoder_blocks; ++b) {
        const int idx = b - 1;
        const int64_t res_dim    = 1536 >> b;
        const int64_t alpha_dim  = 3072 >> b;
        const int64_t kernel_dim = kernel_dims[idx];

        for (int r = 0; r < n_residual_units; ++r) {
            res_init_alpha[idx][r] = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "alpha",  b, r), {1, res_dim, 1},       false);
            res_init_b[idx][r]     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "bias",   b, r), {res_dim},             false);
            res_init_w[idx][r]     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_INITIAL, "weight", b, r), {7, res_dim, res_dim}, false);

            res_final_alpha[idx][r] = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_FINAL,   "alpha",  b, r), {1, res_dim, 1},       false);
            res_final_b[idx][r]     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_FINAL,   "bias",   b, r), {res_dim},             false);
            res_final_w[idx][r]     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_RESIDUAL_UNIT_FINAL,   "weight", b, r), {1, res_dim, res_dim}, false);
        }

        dec_block_alpha[idx] = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "alpha",  b), {1, alpha_dim, 1},                false);
        dec_block_b[idx]     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "bias",   b), {res_dim},                        false);
        dec_block_w[idx]     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_DECODER_BLOCK_FINAL, "weight", b), {kernel_dim, res_dim, alpha_dim}, false);
    }

    audio_encoder_final_alpha = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_FINAL, "alpha"),  {1, 96, 1}, false);
    audio_encoder_final_b     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_FINAL, "bias"),   {1},        false);
    audio_encoder_final_w     = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_FINAL, "weight"), {7, 96, 1}, false);

    // DAC encoder projections are present in some GGUFs but unused for decoding.
    const int skip_optional = TENSOR_NOT_REQUIRED | TENSOR_SKIP;
    for (int i = 0; i < n_codebooks; ++i) {
        create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_IN_PROJ, "weight", i), {1, 1024, 8}, skip_optional);
        create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_IN_PROJ, "bias",   i), {8},            skip_optional);
        quantizer_cb_w[i]   = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_CODEBOOK, "weight", i), {8, 1024},    false);
        quantizer_proj_w[i] = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_OUT_PROJ, "weight", i), {1, 8, 1024}, false);
        quantizer_proj_b[i] = create_tensor(tn(LLM_TENSOR_AUDIO_ENCODER_QUANTIZER_OUT_PROJ, "bias",   i), {1024},       false);
    }

    for (int i = 0; i < n_codebooks; ++i) {
        embed_tokens[i] = create_tensor(tn(LLM_TENSOR_DEC_EMBED_TOKENS, "weight", i), {n_embd, 1089}, false);
    }

    positional_embed = create_tensor(tn(LLM_TENSOR_DEC_POSITIONAL_EMBED), {n_embd, hparams.n_ctx_train}, false);
    create_tensor(tn(LLM_TENSOR_DEC_EMBED_POSITIONS, "weights"), {n_embd, hparams.n_ctx_train}, false);

    tok_embd      = create_tensor(tn(LLM_TENSOR_DEC_EMBED_PROMPTS),               {n_embd, 32128}, false);
    output_norm   = create_tensor(tn(LLM_TENSOR_DEC_LAYER_NORM, "weight"),        {n_embd},        false);
    output_norm_b = create_tensor(tn(LLM_TENSOR_DEC_LAYER_NORM, "bias"),          {n_embd},        false);

    for (int i = 0; i < n_codebooks; ++i) {
        lm_heads[i] = create_tensor(tn(LLM_TENSOR_DEC_LM_HEADS, "head", i), {n_embd, 1088}, false);
    }

    for (int i = 0; i < n_layer; ++i) {
        auto & layer = layers[i];

        layer.attn_norm   = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_NORM, "weight", i), {n_embd}, false);
        layer.attn_norm_b = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_NORM, "bias",   i), {n_embd}, false);

        layer.wq = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_Q,   "weight", i), {n_embd, n_embd},     false);
        layer.wk = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_K,   "weight", i), {n_embd, n_embd_gqa}, false);
        layer.wv = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_V,   "weight", i), {n_embd, n_embd_gqa}, false);
        layer.wo = create_tensor(tn(LLM_TENSOR_DEC_SELF_ATTN_OUT, "weight", i), {n_embd, n_embd},     false);

        wq_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_Q,   "weight", i), {n_embd, n_embd}, false);
        wk_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_K,   "weight", i), {n_embd, n_embd}, false);
        wv_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_V,   "weight", i), {n_embd, n_embd}, false);
        wo_cross[i] = create_tensor(tn(LLM_TENSOR_DEC_ENCODER_ATTN_OUT, "weight", i), {n_embd, n_embd}, false);

        layer.attn_norm_cross = create_tensor(
                tn(LLM_TENSOR_DEC_ENCODER_ATTN_NORM, "weight", i), {n_embd}, false);
        layer.attn_norm_cross_b = create_tensor(
                tn(LLM_TENSOR_DEC_ENCODER_ATTN_NORM, "bias", i), {n_embd}, false);

        layer.ffn_norm   = create_tensor(tn(LLM_TENSOR_DEC_FINAL_LAYER_NORM, "weight", i), {n_embd}, false);
        layer.ffn_norm_b = create_tensor(tn(LLM_TENSOR_DEC_FINAL_LAYER_NORM, "bias",   i), {n_embd}, false);

        layer.ffn_up   = create_tensor(tn(LLM_TENSOR_DEC_FC1, "weight", i), {n_embd, ffn_dim}, false);
        layer.ffn_down = create_tensor(tn(LLM_TENSOR_DEC_FC2, "weight", i), {ffn_dim, n_embd}, false);
    }

    GGML_UNUSED(ml);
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
    const int n_codebooks = 9;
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
            ggml_tensor * emb_i = ggml_get_rows(ctx0, model.embed_tokens[i], tok_view);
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
    const bool has_ext_cross = try_get_external_cross(nullptr, ext_cross_data, ext_n_enc, ext_embd_dim);
    if (has_ext_cross) {
    }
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
        ggml_tensor * head_logit = build_lora_mm(model.lm_heads[i], cur);
        logits_out = (i == 0) ? head_logit : ggml_concat(ctx0, logits_out, head_logit, 0);
    }

    // llama_context copies one tokenizer-sized logits row per output token. Parler
    // has nine 1088-wide heads; place them contiguously at the start of that row
    // and pad the remainder so the generic logits copy stays within bounds.
    const int64_t output_vocab_size = model.tok_embd->ne[1];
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

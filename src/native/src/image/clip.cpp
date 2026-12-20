#include "flux.hpp"
#include "util/weights.hpp"

namespace flux {

// CLIP-L uses the final hidden state at EOS, without the projection head.
std::vector<float> encode_clip(Graph & g, const std::string & path, const std::vector<int32_t> & tokens,
        const InferenceCheckpoint & checkpoint) {
    constexpr int width = 768, vocab = 49408, context = 77, heads = 12, head = width / heads;
    const int count = tokens.size();
    if (count < 2 || count > context || tokens.back() != vocab-1 ||
            std::any_of(tokens.begin(), tokens.end(), [](int t) { return t < 0 || t >= vocab; })) {
        throw std::invalid_argument("Invalid CLIP-L input");
    }
    auto ctx = g.get_ctx();
    llama_jni::Weights source(path);
    ggml_context_ptr weights(ggml_init({256 * ggml_tensor_overhead(), nullptr, true}));
    auto param = [&](const std::string & key, int in, int out = 1) {
        auto t = ggml_new_tensor_2d(weights.get(), GGML_TYPE_F32, in, out);
        return ggml_set_name(t, ("text_model." + key).c_str());
    };
    auto norm = [&](const std::string & key, ggml_tensor * x) {
        return ggml_add(ctx, ggml_mul(ctx, ggml_norm(ctx, x, 1e-5f), param(key+".weight", width)),
                param(key+".bias", width));
    };
    auto linear = [&](const std::string & key, ggml_tensor * x, int out = 768) {
        return ggml_add(ctx, ggml_mul_mat(ctx, param(key+".weight", x->ne[0], out), x), param(key+".bias", out));
    };
    auto ids = g.input(GGML_TYPE_I32, count);
    auto x = ggml_get_rows(ctx, param("embeddings.token_embedding.weight", width, vocab), ids);
    auto pos = param("embeddings.position_embedding.weight", width, context);
    x = ggml_add(ctx, x, ggml_view_2d(ctx, pos, width, count, pos->nb[1], 0));
    for (int i = 0; i < 12; ++i) {
        const auto p = "encoder.layers." + std::to_string(i) + ".";
        auto input = norm(p+"layer_norm1", x);
        auto project = [&](const std::string & name) {
            auto y = linear(p+"self_attn."+name+"_proj", input);
            return ggml_permute(ctx, ggml_reshape_3d(ctx, y, head, heads, count), 0, 2, 1, 3);
        };
        auto scores = ggml_scale(ctx, ggml_mul_mat(ctx, project("k"), project("q")), 1.f / std::sqrt(head));
        scores = ggml_soft_max(ctx, ggml_diag_mask_inf(ctx, scores, 0));
        auto attn = ggml_mul_mat(ctx, ggml_cont(ctx, ggml_transpose(ctx, project("v"))), scores);
        attn = ggml_cont_2d(ctx, ggml_permute(ctx, attn, 0, 2, 1, 3), width, count);
        x = ggml_add(ctx, x, linear(p+"self_attn.out_proj", attn));
        auto ff = linear(p+"mlp.fc1", norm(p+"layer_norm2", x), width*4);
        x = ggml_add(ctx, x, linear(p+"mlp.fc2", ggml_gelu_quick(ctx, ff)));
    }
    x = norm("final_layer_norm", x);
    auto buffer = source.upload(weights.get(), g.gpu ? g.gpu.get() : g.cpu.get(), checkpoint);
    g.prepare(ggml_view_1d(ctx, x, width, (count-1)*x->nb[1]), true);
    ggml_backend_tensor_set(ids, tokens.data(), 0, ggml_nbytes(ids));
    g.run();
    return g.read_output();
}
} // namespace flux

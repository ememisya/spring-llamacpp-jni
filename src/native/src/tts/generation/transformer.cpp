#include "transformer.hpp"
#include <cmath>

namespace llama_jni::tts {

Tensor AudioTransformer::transform(Tensor x, const std::string & prefix, bool predictor) {
    const int width = x->ne[0], count = x->ne[1];
    const int heads = 16, dim = predictor ? 128 : 64;
    const int groups = predictor ? 8 : heads;
    const int inner = predictor ? 3072 : 1024;
    const float eps = predictor ? 1e-6f : 1e-5f;
    const float theta = predictor ? 1e6f : 1e4f;

    auto rms = [&](Tensor a, const std::string & name) {
        return ggml_mul(ctx, ggml_rms_norm(ctx, a, eps), weight(name + ".weight", a->ne[0]));
    };
    for (int layer = 0; layer < (predictor ? 5 : 8); ++layer) {
        const auto p = prefix + "blk." + std::to_string(layer) + ".";
        auto residual = [&](Tensor y, const char * scale) {
            if (!predictor) y = ggml_mul(ctx, y, weight(p + scale, width));
            x = ggml_add(ctx, x, y);
        };
        auto h = rms(x, p + "ln1");
        auto rotate = [&](const std::string & name, int n) {
            auto a = ggml_reshape_3d(ctx, linear(h, p + name, n * dim, false), dim, n, count);
            if (predictor) a = rms(a, p + name + "_norm");
            return ggml_rope_ext(ctx, a, positions, nullptr, dim, GGML_ROPE_TYPE_NEOX,
                    0, theta, 1, 0, 1, 0, 0);
        };
        auto q = ggml_permute(ctx, rotate("attn_q", heads), 0, 2, 1, 3);
        auto cached = [&](Tensor a) {
            auto rows = remember(ggml_reshape_2d(ctx, a, groups * dim, count));
            return ggml_permute(ctx, ggml_reshape_3d(ctx, rows, dim, groups, rows->ne[1]), 0, 2, 1, 3);
        };
        auto k = cached(rotate("attn_k", groups));
        auto v = cached(linear(h, p + "attn_v", groups * dim, false));
        auto scores = ggml_soft_max_ext(ctx, ggml_mul_mat(ctx, k, q), mask, 1.f / std::sqrt(float(dim)), 0);
        auto values = ggml_mul_mat(ctx, ggml_cont(ctx, ggml_transpose(ctx, v)), scores);
        auto combined = ggml_cont_2d(ctx, ggml_permute(ctx, values, 0, 2, 1, 3), dim * heads, count);
        residual(linear(combined, p + "attn_out", width, false), "ls1.weight");

        h = rms(x, p + "ln2");
        auto gate = ggml_silu(ctx, linear(h, p + "ffn_gate", inner, false));
        auto up = linear(h, p + "ffn_up", inner, false);
        residual(linear(ggml_mul(ctx, gate, up), p + "ffn_down", width, false), "ls2.weight");
    }
    return rms(x, prefix + "output_norm");
}

} // namespace llama_jni::tts

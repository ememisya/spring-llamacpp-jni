#include "mimi.hpp"

#include <numeric>

namespace llama_jni::tts {

namespace {
constexpr int strides[] = {4, 5, 6};
constexpr int rate_ratio = 16;
constexpr int channels = 512;
static_assert(strides[0] * strides[1] * strides[2] * rate_ratio == Mimi::frame_samples);
}

// History lives on the backend. Read the previous window and save the corresponding
// contiguous tail of the current one for the next run of this same graph.
Tensor Mimi::remember(Tensor previous, Tensor next) {
    state.emplace_back(previous, ggml_cont(ctx, next));
    return previous;
}

Tensor Mimi::prepend(Tensor x, int count, int axis, bool repeat_first) {
    const int width = axis == 0 ? count : x->ne[0];
    const int height = axis == 0 ? x->ne[1] : count;
    auto previous = cache(width, height);
    auto left = previous;
    if (repeat_first) {
        // The encoder's last downsampler replicates the first sample on a cold start.
        auto start = ggml_view_2d(ctx, x, 1, height, x->nb[1], 0);
        auto pad = ggml_mul(ctx, ggml_repeat(ctx, start, previous), first);
        left = ggml_add(ctx, previous, pad);
    }
    auto combined = ggml_concat(ctx, left, x, axis);
    remember(previous, ggml_view_2d(ctx, combined, width, height, combined->nb[1],
            x->ne[axis] * combined->nb[axis]));
    return combined;
}

// SEANet uses time-major [samples, channels] activations and causal convolutions.
Tensor Mimi::conv(Tensor x, const std::string & name, int kernel, int out, int stride, bool resample) {
    auto w = weight(name + ".weight", kernel, x->ne[1], out);
    if (kernel > stride) x = prepend(x, kernel - stride, 0, resample);
    auto bias = resample ? nullptr : weight(name + ".bias", out);
    return conv1d(ctx, x, w, bias, stride, 0, 1);
}

// All upsampling kernels span two strides. Add the previous window's last stride
// to this window's first, before applying the bias exactly once per output sample.
Tensor Mimi::upsample(Tensor x, const std::string & name, int stride, int out, bool depthwise) {
    const int kernel = 2 * stride;
    const int steps = x->ne[0];
    auto w = weight(name + ".weight", kernel, depthwise ? 1 : out, x->ne[1]);
    Tensor columns;
    if (depthwise) {
        auto per_channel = ggml_mul_mat(ctx, ggml_reshape_3d(ctx, w, 1, kernel, out),
                ggml_reshape_3d(ctx, x, 1, steps, out));
        columns = ggml_cont_2d(ctx, ggml_permute(ctx, per_channel, 0, 2, 1, 3), kernel * out, steps);
    } else {
        auto filters = ggml_reshape_2d(ctx, w, kernel * out, x->ne[1]);
        columns = ggml_mul_mat(ctx, ggml_cont(ctx, ggml_transpose(ctx, filters)),
                ggml_cont(ctx, ggml_transpose(ctx, x)));
    }
    auto full = ggml_col2im_1d(ctx, columns, stride, out, 0);
    auto slice = [&](int start, int length) {
        return ggml_view_2d(ctx, full, length, out, full->nb[1], start * full->nb[0]);
    };
    const int length = steps * stride;
    auto tail = remember(cache(stride, out), slice(length, stride));
    auto y = ggml_add(ctx, slice(0, stride), tail);
    if (steps > 1) y = ggml_concat(ctx, y, slice(stride, length - stride), 0);
    return depthwise ? y : ggml_add(ctx, y, ggml_reshape_2d(ctx, weight(name + ".bias", out), 1, out));
}

Tensor Mimi::residual(Tensor x, const std::string & name) {
    auto h = conv(ggml_elu(ctx, x), name + ".res_conv1", 3, x->ne[1] / 2);
    h = conv(ggml_elu(ctx, h), name + ".res_conv2", 1, x->ne[1]);
    return ggml_add(ctx, x, h);
}

Tensor Mimi::transformer(Tensor x, const std::string & prefix) {
    constexpr int heads = 8;
    constexpr int size = channels / heads;
    const int count = frames * rate_ratio;
    positions = input(count, 1, GGML_TYPE_I32);
    mask = input(history + count, count);
    x = ggml_cont(ctx, ggml_transpose(ctx, x));
    for (int layer = 0; layer < 2; ++layer) {
        const auto p = prefix + ".blk." + std::to_string(layer);
        auto h = norm(x, p + ".ln1", 1e-5f);
        auto project = [&](const std::string & key, bool rotate, bool cache) {
            auto value = linear(h, p + ".attn_" + key, channels, false);
            if (rotate) {
                auto split = ggml_reshape_3d(ctx, value, size, heads, count);
                value = ggml_reshape_2d(ctx, ggml_rope(ctx, split, positions, size, GGML_ROPE_TYPE_NORMAL),
                        channels, count);
            }
            if (cache) value = prepend(value, history, 1);
            auto split = ggml_reshape_3d(ctx, value, size, heads, value->ne[1]);
            return ggml_permute(ctx, split, 0, 2, 1, 3);
        };
        auto q = project("q", true, false);
        auto k = project("k", true, true);
        auto v = project("v", false, true);
        auto scores = ggml_soft_max_ext(ctx, ggml_mul_mat(ctx, k, q), mask, 1.f / std::sqrt(size), 0.f);
        auto mixed = ggml_mul_mat(ctx, ggml_cont(ctx, ggml_transpose(ctx, v)), scores);
        mixed = ggml_cont_2d(ctx, ggml_permute(ctx, mixed, 0, 2, 1, 3), channels, count);
        auto attn = linear(mixed, p + ".attn_out", channels, false);
        x = ggml_add(ctx, x, ggml_mul(ctx, attn, weight(p + ".ls1.weight", channels)));
        auto ff = linear(norm(x, p + ".ln2", 1e-5f), p + ".ffn_up", channels * 4, false);
        ff = linear(ggml_gelu(ctx, ff), p + ".ffn_down", channels, false);
        x = ggml_add(ctx, x, ggml_mul(ctx, ff, weight(p + ".ls2.weight", channels)));
    }
    return ggml_cont(ctx, ggml_transpose(ctx, x));
}

Tensor Mimi::encode() {
    samples = input(frames * frame_samples);
    first = input(1);
    auto x = conv(samples, "a.seanet.conv_in", 7, 64);
    for (int i = 0; i < 3; ++i) {
        const auto block = "a.seanet.blk." + std::to_string(i);
        x = residual(x, block);
        x = conv(ggml_elu(ctx, x), block + ".scale_conv", 2 * strides[i], 2 * x->ne[1], strides[i]);
    }
    x = conv(ggml_elu(ctx, x), "a.seanet.conv_out", 3, channels);
    x = transformer(x, "a");
    x = conv(x, "a.downsample.conv", 2 * rate_ratio, latent_size, rate_ratio, true);
    return linear(ggml_cont(ctx, ggml_transpose(ctx, x)), "a.speaker_proj", width, false);
}

Tensor Mimi::decode() {
    samples = input(latent_size, frames);
    auto x = ggml_mul(ctx, samples, weight("a.gen.emb_std", latent_size));
    x = ggml_add(ctx, x, weight("a.gen.emb_mean", latent_size));
    x = linear(x, "a.gen.wav.quant_out", channels, false);
    x = upsample(ggml_cont(ctx, ggml_transpose(ctx, x)), "a.gen.wav.upsample", rate_ratio, channels, true);
    x = transformer(x, "a.gen.wav.tfm");
    x = conv(x, "a.gen.wav.seanet.conv_in", 7, channels);
    for (int i = 0; i < 3; ++i) {
        const auto block = "a.gen.wav.seanet.blk." + std::to_string(i);
        x = upsample(ggml_elu(ctx, x), block + ".scale_conv", strides[2 - i], x->ne[1] / 2);
        x = residual(x, block);
    }
    return ggml_clamp(ctx, conv(ggml_elu(ctx, x), "a.gen.wav.seanet.conv_out", 3, 1), -1, 1);
}

Mimi::Mimi(AudioProjector & model, bool encoding, int count)
        : WeightedGraph(model.backends, model.weights.tensors, model.checkpoint),
          width(model.weights.width), encoding(encoding), frames(std::min(window, count)) {
    if (frames <= 0) throw std::invalid_argument("Pocket TTS needs at least one audio frame");
    result = encoding ? encode() : decode();
    for (const auto & slot : state) output(slot.second);
    output(result);
    prepare();
}

std::vector<float> Mimi::process(const std::vector<float> & data) {
    const int in = encoding ? frame_samples : latent_size;
    const int out = encoding ? width : frame_samples;
    const int count = frames * rate_ratio;
    const int keys = history + count;
    if (data.empty() || data.size() % in) throw std::invalid_argument("Incomplete Pocket TTS frames");
    std::vector<float> values(data.size() / in * out);
    std::vector<int32_t> pos(count);
    std::vector<float> bias(keys * count);
    for (size_t offset = 0; offset < data.size() / in; offset += frames) {
        for (auto & slot : state) {
            if (offset == 0) ggml_backend_tensor_memset(slot.first, 0, 0, ggml_nbytes(slot.first));
            else ggml_backend_tensor_copy(slot.second, slot.first);
        }
        if (encoding) {
            const float start = offset == 0 ? 1.f : 0.f;
            ggml_backend_tensor_set(first, &start, 0, sizeof(start));
        }
        std::iota(pos.begin(), pos.end(), int(offset * rate_ratio));
        std::fill(bias.begin(), bias.end(), -INFINITY);
        for (int q = 0; q < count; ++q) {
            // Only the last 250 positions, including the current position, can contribute.
            auto end = bias.begin() + q * keys + history + q + 1;
            std::fill(end - std::min(history + 1, pos[q] + 1), end, 0.f);
        }
        ggml_backend_tensor_set(positions, pos.data(), 0, ggml_nbytes(positions));
        ggml_backend_tensor_set(mask, bias.data(), 0, ggml_nbytes(mask));
        const size_t take = std::min<size_t>(frames, data.size() / in - offset);
        if (take < frames) ggml_backend_tensor_memset(samples, 0, 0, ggml_nbytes(samples));
        ggml_backend_tensor_set(samples, data.data() + offset * in, 0, take * in * sizeof(float));
        run();
        ggml_backend_tensor_get(result, values.data() + offset * out, 0, take * out * sizeof(float));
    }
    return values;
}

} // namespace llama_jni::tts

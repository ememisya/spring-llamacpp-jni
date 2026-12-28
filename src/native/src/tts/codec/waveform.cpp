#include "waveform.hpp"
#include <cmath>
#include <numeric>

namespace llama_jni::tts {

Tensor WaveformDecoder::transpose(Tensor x) {
    return ggml_cont(ctx, ggml_transpose(ctx, x));
}

// Save only the portion that the following block can see.
Tensor WaveformDecoder::remember(Tensor x) {
    auto past = cache(x->ne[0], window - 1);
    auto all = ggml_concat(ctx, past, x, 1);
    auto next = ggml_cont(ctx, ggml_view_2d(ctx, all, x->ne[0], window - 1,
            all->nb[1], frames * all->nb[1]));
    history.emplace_back(past, next);
    return all;
}

Tensor WaveformDecoder::prepend(Tensor x, int length) {
    if (!length) return x;
    auto past = cache(length, x->ne[1]);
    auto all = ggml_concat(ctx, past, x, 0);
    auto next = ggml_cont(ctx, ggml_view_2d(ctx, all, length, x->ne[1], all->nb[1], x->ne[0] * all->nb[0]));
    history.emplace_back(past, next);
    return all;
}

Tensor WaveformDecoder::convolution(Tensor x, const std::string & name, int size, int channels, int dilation) {
    auto kernel = weight(name + ".weight", size, x->ne[1], channels);
    return conv1d(ctx, prepend(x, (size - 1) * dilation), kernel, weight(name + ".bias", channels), 1, 0, dilation);
}

Tensor WaveformDecoder::upsample(Tensor x, const std::string & name, int stride, int channels, bool overlap) {
    const int size = overlap ? stride * 2 : stride;
    auto w = weight(name + ".weight", size, channels, x->ne[1]);
    auto matrix = transpose(ggml_reshape_2d(ctx, w, channels * size, x->ne[1]));
    auto y = ggml_col2im_1d(ctx, ggml_mul_mat(ctx, matrix, transpose(x)), stride, channels, 0);
    if (overlap) {
        const int count = stride * x->ne[0];
        auto slice = [&](int start, int n) {
            return ggml_view_2d(ctx, y, n, channels, y->nb[1], start * y->nb[0]);
        };
        auto past = cache(stride, channels);
        history.emplace_back(past, ggml_cont(ctx, slice(count, stride)));
        auto first = ggml_add(ctx, slice(0, stride), past);
        y = ggml_concat(ctx, first, slice(stride, count - stride), 0);
    }
    return ggml_add(ctx, y, ggml_reshape_2d(ctx, weight(name + ".bias", channels), 1, channels));
}

Tensor WaveformDecoder::activate(Tensor x, const std::string & name) {
    auto param = [&](const char * suffix) {
        return ggml_reshape_2d(ctx, weight(name + suffix, x->ne[1]), 1, x->ne[1]);
    };
    auto sine = ggml_sin(ctx, ggml_mul(ctx, x, param(".alpha")));
    return ggml_add(ctx, x, ggml_mul(ctx, ggml_sqr(ctx, sine), param(".beta")));
}

Tensor WaveformDecoder::dequantize() {
    const std::string p = "a.gen.wav.quant.";
    auto table = weight(p + "rest.codebook.weight", 256, 2048, 15);
    Tensor first = nullptr, rest = nullptr;
    for (int i = 0; i < 16; ++i) {
        auto ids = ggml_view_1d(ctx, codes, frames, i * codes->nb[1]);
        auto group = i ? ggml_view_2d(ctx, table, 256, 2048, table->nb[1], (i - 1) * table->nb[2])
                       : weight(p + "first.codebook.weight", 256, 2048);
        auto rows = ggml_get_rows(ctx, group, ids);
        if (!i) first = rows;
        else rest = rest ? ggml_add(ctx, rest, rows) : rows;
    }
    return ggml_add(ctx, linear(first, p + "first.out_proj", 512, false),
            linear(rest, p + "rest.out_proj", 512, false));
}

WaveformDecoder::WaveformDecoder(AudioProjector & audio, int count)
        : AudioTransformer(audio), frames(std::min(count, 24)) {
    const std::string p = "a.gen.wav.";
    codes = input(frames, 16, GGML_TYPE_I32);
    positions = input(frames, 1, GGML_TYPE_I32);
    mask = input(window - 1 + frames, frames);
    auto x = convolution(transpose(dequantize()), p + "pre_conv", 3, 1024);
    auto hidden = transform(linear(transpose(x), p + "tfm.in_proj", 512), p + "tfm.", false);
    x = transpose(linear(hidden, p + "tfm.out_proj", 1024));
    for (int i = 0; i < 2; ++i) {
        auto b = p + "up.blk." + std::to_string(i) + ".";
        x = upsample(x, b + "conv", 2, 1024, false);
        auto h = ggml_conv_1d_dw(ctx, weight(b + "dwconv.weight", 7, 1, 1024), prepend(x, 6), 1, 0, 1);
        h = ggml_add(ctx, transpose(ggml_reshape_2d(ctx, h, x->ne[0], 1024)), weight(b + "dwconv.bias", 1024));
        h = ggml_gelu(ctx, linear(norm(h, b + "norm", 1e-6f), b + "pw1", 4096));
        h = ggml_mul(ctx, linear(h, b + "pw2", 1024), weight(b + "gamma", 1024));
        x = ggml_add(ctx, x, transpose(h));
    }
    x = convolution(x, p + "dac.entry", 7, 1536);
    int block = 0;
    for (int stride : {8, 5, 4, 3}) {
        const auto b = p + "dac.blk." + std::to_string(block++) + ".";
        x = upsample(activate(x, b + "snake"), b + "conv", stride, x->ne[1] / 2, true);
        int unit = 0;
        for (int dilation : {1, 3, 9}) {
            const auto r = b + "res." + std::to_string(unit++) + ".";
            auto h = convolution(activate(x, r + "act1"), r + "conv1", 7, x->ne[1], dilation);
            x = ggml_add(ctx, x, convolution(activate(h, r + "act2"), r + "conv2", 1, x->ne[1]));
        }
    }
    pcm = ggml_clamp(ctx, convolution(activate(x, p + "dac.post_snake"), p + "dac.post_conv", 7, 1), -1, 1);
    output(pcm);
    for (const auto & slot : history) output(slot.second);
    prepare();
}

std::vector<float> WaveformDecoder::decode(const std::vector<AudioCodes> & sequence) {
    for (auto [past, next] : history) ggml_backend_tensor_memset(past, 0, 0, ggml_nbytes(past));
    std::vector<float> result(sequence.size() * samples_per_frame);
    std::vector<int32_t> ids(frames * 16), pos(frames);
    std::vector<float> bias(ggml_nelements(mask));
    for (size_t start = 0; start < sequence.size(); start += frames) {
        std::iota(pos.begin(), pos.end(), start);
        const int count = std::min<size_t>(frames, sequence.size() - start);
        for (int i = 0; i < frames; ++i) {
            for (int g = 0; g < 16; ++g) ids[g * frames + i] = i < count ? sequence[start + i][g] : 0;
            for (int j = 0; j < mask->ne[0]; ++j) {
                const int age = window - 1 + i - j;
                bias[i * mask->ne[0] + j] = age >= 0 && age < window && age <= pos[i] ? 0 : -INFINITY;
            }
        }
        ggml_backend_tensor_set(codes, ids.data(), 0, ggml_nbytes(codes));
        ggml_backend_tensor_set(positions, pos.data(), 0, ggml_nbytes(positions));
        ggml_backend_tensor_set(mask, bias.data(), 0, ggml_nbytes(mask));
        run();
        ggml_backend_tensor_get(pcm, result.data() + start * samples_per_frame, 0,
                count * samples_per_frame * sizeof(float));
        for (auto [past, next] : history) ggml_backend_tensor_copy(next, past);
    }
    return result;
}

} // namespace llama_jni::tts

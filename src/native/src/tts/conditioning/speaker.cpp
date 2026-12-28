#include "projector.hpp"
#include "tts/audio/decoder.hpp"
#include "tts/audio/spectrogram.hpp"

namespace llama_jni::tts {
namespace {

// ECAPA-TDNN produces one speaker vector irrespective of the recording length.
class SpeakerEncoder : private WeightedGraph {
    Tensor transpose(Tensor x) {
        return ggml_cont(ctx, ggml_transpose(ctx, x));
    }

    Tensor conv(Tensor x, const std::string & name, int channels, int kernel = 1, int dilation = 1) {
        auto w = weight(name + ".weight", kernel, x->ne[0], channels);
        auto b = weight(name + ".bias", channels);
        if (kernel == 1) {
            return ggml_add(ctx, ggml_mul_mat(ctx, ggml_reshape_2d(ctx, w, x->ne[0], channels), x), b);
        }
        const int pad = dilation * (kernel / 2);
        auto padded = ggml_pad_reflect_1d(ctx, transpose(x), pad, pad);
        return transpose(conv1d(ctx, padded, w, b, 1, 0, dilation));
    }

    Tensor block(Tensor x, int index) {
        const auto p = "a.blk." + std::to_string(index) + ".";
        auto h = ggml_relu(ctx, conv(x, p + "conv_pw1", 512));
        Tensor groups = nullptr, previous = nullptr;
        for (int i = 0; i < 8; ++i) {
            auto part = ggml_cont(ctx, ggml_view_2d(ctx, h, 64, h->ne[1], h->nb[1], i * 64 * h->nb[0]));
            if (i > 1) part = ggml_add(ctx, part, previous);
            if (i) part = ggml_relu(ctx, conv(part, p + "res2." + std::to_string(i - 1), 64, 3, index + 1));
            groups = groups ? ggml_concat(ctx, groups, part, 0) : part;
            previous = part;
        }
        auto y = ggml_relu(ctx, conv(groups, p + "conv_pw2", 512));
        auto mean = transpose(ggml_mean(ctx, transpose(y)));
        auto gate = ggml_relu(ctx, conv(mean, p + "se_conv1", 128));
        gate = ggml_sigmoid(ctx, conv(gate, p + "se_conv2", 512));
        return ggml_add(ctx, x, ggml_mul(ctx, y, gate));
    }

    Tensor pool(Tensor x) {
        auto stats = [&](Tensor attention) {
            auto reduce = [&](Tensor a) {
                return transpose(attention ? ggml_sum_rows(ctx, transpose(ggml_mul(ctx, a, attention)))
                                           : ggml_mean(ctx, transpose(a)));
            };
            auto mean = reduce(x);
            auto variance = reduce(ggml_sqr(ctx, ggml_sub(ctx, x, mean)));
            auto deviation = ggml_sqrt(ctx, ggml_scale_bias(ctx, variance, 1, 1e-12f));
            return ggml_concat(ctx, mean, deviation, 0);
        };
        auto global = ggml_repeat_4d(ctx, stats(nullptr), 2 * x->ne[0], x->ne[1], 1, 1);
        auto features = ggml_concat(ctx, x, global, 0);
        auto h = ggml_tanh(ctx, ggml_relu(ctx, conv(features, "a.asp_tdnn", 128)));
        auto scores = transpose(conv(h, "a.asp_attn", 1536));
        return stats(transpose(ggml_soft_max(ctx, scores)));
    }

public:
    explicit SpeakerEncoder(AudioProjector & audio) : WeightedGraph(audio.backends, audio.weights.tensors, audio.checkpoint) {}

    std::vector<float> encode(const std::vector<float> & mel, int width) {
        auto features = input(128, mel.size() / 128);
        auto x = ggml_relu(ctx, conv(features, "a.conv1d.0", 512, 5));
        Tensor layers = nullptr;
        for (int i = 1; i <= 3; ++i) {
            x = block(x, i);
            layers = layers ? ggml_concat(ctx, layers, x, 0) : x;
        }
        auto pooled = pool(ggml_relu(ctx, conv(layers, "a.conv_out", 1536)));
        auto voice = conv(pooled, "mm.a.fc", width);
        output(voice);
        prepare();
        ggml_backend_tensor_set(features, mel.data(), 0, ggml_nbytes(features));
        run();
        std::vector<float> result(width);
        ggml_backend_tensor_get(voice, result.data(), 0, ggml_nbytes(voice));
        return result;
    }
};

} // namespace

std::vector<float> speaker_vector(AudioProjector & audio, const std::vector<uint8_t> & sample) {
    auto pcm = decode_mono(sample, 24000, 30 * 24000);
    return SpeakerEncoder(audio).encode(log_mel_spectrogram(pcm), audio.weights.width);
}

} // namespace llama_jni::tts

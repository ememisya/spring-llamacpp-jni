#include "flux.hpp"
#include "llama-flux.h"
#include "util/weights.hpp"

namespace flux {
namespace {
using Tensor = ggml_tensor *;

class Autoencoder {
    llama_jni::Weights file;
    const std::string prefix;
    const int channels;
    ggml_context_ptr weights;
    ggml_backend_buffer_ptr buffer;
    ggml_context * ctx;
    Tensor latent_input = nullptr;
    Tensor mean_input = nullptr;
    Tensor scale_input = nullptr;

    Tensor weight(const std::string & key, int channels) {
        auto v = ggml_new_tensor_1d(weights.get(), GGML_TYPE_F32, channels);
        ggml_set_name(v, (prefix + key).c_str());
        return ggml_reshape_3d(ctx, v, 1, 1, channels);
    }

    Tensor conv(Tensor x, const std::string & name, int channels, int kernel = 3, int stride = 1) {
        auto w = ggml_new_tensor_4d(weights.get(), GGML_TYPE_F32, kernel, kernel, x->ne[2], channels);
        ggml_set_name(w, (prefix + name + ".weight").c_str());
        auto out = stride == 1 ? ggml_conv_2d_s1_ph(ctx, w, x) :
                ggml_conv_2d(ctx, w, ggml_pad(ctx, x, 1, 1, 0, 0), 2, 2, 0, 0, 1, 1);
        return ggml_add(ctx, out, weight(name + ".bias", channels));
    }

    Tensor norm(Tensor x, const std::string & name) {
        auto normalized = ggml_group_norm(ctx, x, 32, 1e-6f);
        return ggml_add(ctx, ggml_mul(ctx, normalized, weight(name + ".weight", x->ne[2])),
                weight(name + ".bias", x->ne[2]));
    }

    Tensor residual(Tensor x, const std::string & name, int channels) {
        auto y = conv(ggml_silu(ctx, norm(x, name + ".norm1")), name + ".conv1", channels);
        y = conv(ggml_silu(ctx, norm(y, name + ".norm2")), name + ".conv2", channels);
        if (x->ne[2] != channels) x = conv(x, name + ".nin_shortcut", channels, 1);
        return ggml_add(ctx, x, y);
    }

    Tensor attention(Tensor x) {
        auto h = norm(x, "mid.attn_1.norm");
        const int length = x->ne[0] * x->ne[1];
        auto project = [&](const std::string & name) {
            return ggml_reshape_2d(ctx, conv(h, "mid.attn_1." + name, 512, 1), length, 512);
        };
        auto q = ggml_cont(ctx, ggml_transpose(ctx, project("q")));
        auto k = ggml_cont(ctx, ggml_transpose(ctx, project("k")));
        auto v = project("v");
        auto scores = ggml_soft_max(ctx, ggml_scale(ctx, ggml_mul_mat(ctx, k, q), 1.0f / std::sqrt(512.0f)));
        auto y = ggml_cont(ctx, ggml_transpose(ctx, ggml_mul_mat(ctx, v, scores)));
        y = ggml_reshape_3d(ctx, y, x->ne[0], x->ne[1], 512);
        return ggml_add(ctx, x, conv(y, "mid.attn_1.proj_out", 512, 1));
    }

public:
    Autoencoder(const std::string & path, ggml_context * ctx, bool encode, int version)
        : file(path), prefix(encode ? "encoder." : "decoder."), channels(version == 1 ? 16 : 32),
          weights(ggml_init({256 * ggml_tensor_overhead(), nullptr, true})), ctx(ctx) {}

    Tensor encode(Tensor x, ggml_backend_t backend, const InferenceCheckpoint & checkpoint) {
        x = conv(x, "conv_in", 128);
        for (int level = 0; level < 4; ++level) {
            const auto name = "down." + std::to_string(level);
            const int width = std::min(512, 128 << level);
            x = residual(x, name + ".block.0", width);
            x = residual(x, name + ".block.1", width);
            if (level < 3) x = conv(x, name + ".downsample.conv", width, 3, 2);
        }
        x = residual(x, "mid.block_1", 512);
        x = residual(attention(x), "mid.block_2", 512);
        x = conv(ggml_silu(ctx, norm(x, "norm_out")), "conv_out", 2*channels);
        if (channels == 32) x = conv(x, "quant_conv", 2*channels, 1);
        buffer = file.upload(weights.get(), backend, checkpoint);
        return ggml_view_3d(ctx, x, x->ne[0], x->ne[1], channels, x->nb[1], x->nb[2], 0);
    }

    // Invert unpack on the device, keeping the posterior mean and grouping 2x2 patches.
    Tensor pack(Graph & graph, Tensor x) {
        const int w = x->ne[0] / 2, h = x->ne[1] / 2;
        x = ggml_reshape_4d(ctx, x, 2*w, 2, h, channels);
        x = ggml_cont(ctx, ggml_permute(ctx, x, 0, 1, 3, 2));
        x = ggml_reshape_4d(ctx, x, 2, w, 2*channels, h);
        x = ggml_cont(ctx, ggml_permute(ctx, x, 0, 2, 1, 3));
        x = ggml_reshape_2d(ctx, x, 4*channels, w*h);
        mean_input = graph.input(GGML_TYPE_F32, 4*channels);
        scale_input = graph.input(GGML_TYPE_F32, 4*channels);
        return ggml_div(ctx, ggml_sub(ctx, x, mean_input), scale_input);
    }

    Tensor unpack(Graph & graph, int w, int h) {
        // Flattened [32, 2, 2] patches become adjacent pairs of pixels on
        // each axis. Keep normalization and both permutations on the backend.
        latent_input = graph.input(GGML_TYPE_F32, 4*channels, w * h);
        mean_input = graph.input(GGML_TYPE_F32, 4*channels);
        scale_input = graph.input(GGML_TYPE_F32, 4*channels);
        auto x = ggml_add(ctx, ggml_mul(ctx, latent_input, scale_input), mean_input);
        x = ggml_reshape_4d(ctx, x, 2, 2*channels, w, h);
        x = ggml_cont(ctx, ggml_permute(ctx, x, 0, 2, 1, 3));
        x = ggml_reshape_4d(ctx, x, 2 * w, 2, channels, h);
        x = ggml_cont(ctx, ggml_permute(ctx, x, 0, 1, 3, 2));
        return ggml_reshape_3d(ctx, x, 2 * w, 2 * h, channels);
    }

    void set_inputs(const std::vector<float> & latents = {}) {
        if (latent_input) {
            if (latents.size() != size_t(ggml_nelements(latent_input))) throw std::invalid_argument("Invalid latent size");
            ggml_backend_tensor_set(latent_input, latents.data(), 0, ggml_nbytes(latent_input));
        }
        std::vector<float> values(4*channels);
        if (channels == 16) std::fill(values.begin(), values.end(), 0.1159f);
        else file.load("bn.running_mean", {4*channels}, values);
        ggml_backend_tensor_set(mean_input, values.data(), 0, ggml_nbytes(mean_input));
        if (channels == 16) std::fill(values.begin(), values.end(), 1.f / 0.3611f);
        else {
            file.load("bn.running_var", {4*channels}, values);
            for (auto & v : values) v = std::sqrt(v + 1e-4f);
        }
        ggml_backend_tensor_set(scale_input, values.data(), 0, ggml_nbytes(scale_input));
    }

    Tensor build(Tensor input, ggml_backend_t backend, const InferenceCheckpoint & checkpoint) {
        if (channels == 32) input = conv(input, "post_quant_conv", channels, 1);
        auto x = conv(input, "conv_in", 512);
        x = residual(x, "mid.block_1", 512);
        x = residual(attention(x), "mid.block_2", 512);
        for (int level = 3; level >= 0; --level) {
            const auto name = "up." + std::to_string(level);
            const int channels = std::min(512, 128 << level);
            for (int block = 0; block < 3; ++block) {
                x = residual(x, name + ".block." + std::to_string(block), channels);
            }
            if (level > 0) {
                x = conv(ggml_upscale(ctx, x, 2, GGML_SCALE_MODE_NEAREST), name + ".upsample.conv", channels);
            }
        }
        x = conv(ggml_silu(ctx, norm(x, "norm_out")), "conv_out", 3);
        buffer = file.upload(weights.get(), backend, checkpoint);
        return x;
    }
};
} // namespace

std::vector<float> encode_reference(Graph & g, const std::string & path, const Reference & ref, int version,
        const InferenceCheckpoint & checkpoint) {
    Autoencoder encoder(path, g.get_ctx(), true, version);
    auto input = g.input(GGML_TYPE_F32, ref.width, ref.height, 3);
    auto latent = encoder.encode(input, g.gpu ? g.gpu.get() : g.cpu.get(), checkpoint);
    g.prepare(encoder.pack(g, latent), true);
    encoder.set_inputs();
    const auto n = ref.pixels.size();
    std::vector<float> rgb(n * 3);
    for (size_t i = 0; i < n; ++i) {
        for (int c = 0; c < 3; ++c) rgb[i+c*n] = ((ref.pixels[i] >> (16-8*c)) & 255) / 127.5f - 1.f;
    }
    ggml_backend_tensor_set(input, rgb.data(), 0, ggml_nbytes(input));
    g.run();
    return g.read_output();
}

std::vector<int32_t> decode(Graph & g, const std::string & path, const std::vector<float> & latents,
        int width, int height, int version, const InferenceCheckpoint & checkpoint) {
    Autoencoder decoder(path, g.get_ctx(), false, version);
    auto input = decoder.unpack(g, width / llama_flux::patch_size, height / llama_flux::patch_size);
    g.prepare(decoder.build(input, g.gpu ? g.gpu.get() : g.cpu.get(), checkpoint), true);
    decoder.set_inputs(latents);
    g.run();
    auto output = g.read_output();
    checkpoint();
    const int count = width * height;
    std::vector<int32_t> rgb(count);
    for (int i = 0; i < count; ++i) {
        for (int channel = 0; channel < 3; ++channel) {
            const float v = std::clamp(output[i + channel * count], -1.0f, 1.0f);
            rgb[i] = (rgb[i] << 8) | int((v + 1) * 127.5f);
        }
    }
    return rgb;
}

} // namespace flux

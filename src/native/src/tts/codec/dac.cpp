/**
 * @file dac.cpp
 * Decodes Parler audio codebook frames through the ggml DAC graph.
 */

#include "dac.hpp"
#include "util/graph.hpp"
#include "models/models.h"

#include <algorithm>
#include <cstdint>
#include <vector>

namespace {

/**
 * Builds the DAC Snake1D activation: x + sin²(alpha*x) / alpha.
 *
 * @param ctx0 graph-building context
 * @param x activation input tensor
 * @param alpha learned channel-wise Snake parameter, or null for identity
 * @param one_t scalar tensor containing one
 * @return activated tensor
 */
ggml_tensor* build_snake1d(
    ggml_context* ctx0,
    ggml_tensor* x,
    ggml_tensor* alpha,
    ggml_tensor* one_t) {
    if (!alpha) return x;

    const int64_t channels = alpha->ne[1];
    ggml_tensor* alpha_2d = ggml_reshape_2d(ctx0, alpha, 1, channels);
    ggml_tensor* scaled_x = ggml_mul(ctx0, x, alpha_2d);
    ggml_tensor* sine = ggml_sin(ctx0, scaled_x);
    ggml_tensor* sine_squared = ggml_mul(ctx0, sine, sine);
    ggml_tensor* alpha_1d = ggml_cont(ctx0, ggml_reshape_1d(ctx0, alpha, channels));
    ggml_tensor* ones = ggml_repeat(ctx0, one_t, alpha_1d);
    ggml_tensor* inverse_alpha_1d = ggml_div(ctx0, ones, alpha_1d);
    ggml_tensor* inverse_alpha_2d = ggml_reshape_2d(ctx0, inverse_alpha_1d, 1, channels);
    ggml_tensor* inverse_alpha = ggml_repeat(ctx0, inverse_alpha_2d, x);
    return ggml_add(ctx0, x, ggml_mul(ctx0, sine_squared, inverse_alpha));
}

}  // namespace

ggml_tensor* build_dac_upsample(
        ggml_context* ctx,
        ggml_tensor* input,
        ggml_tensor* weight,
        int32_t stride,
        int32_t padding,
        ggml_backend_t matrix_backend) {
    // Multiply over input channels, then overlap and add the kernel positions.
    // This uses the GPU's GEMM path for the expensive part of the upsample.
    if (matrix_backend && weight->type == GGML_TYPE_F32) {
        const auto filters = ggml_reshape_2d(ctx, weight, weight->ne[0] * weight->ne[1], weight->ne[2]);
        const auto filters_by_channel = ggml_cont(ctx, ggml_transpose(ctx, filters));
        const auto input_by_channel = ggml_cont(ctx, ggml_transpose(ctx, input));
        const auto columns = ggml_mul_mat(ctx, filters_by_channel, input_by_channel);
        ggml_prec_set_acc(columns, GGML_PREC_F32);
        const auto output = ggml_col2im_1d(ctx, columns, stride, static_cast<int32_t>(weight->ne[1]), padding);
        if (ggml_backend_supports_op(matrix_backend, columns) && ggml_backend_supports_op(matrix_backend, output)) {
            return output;
        }
    }
    const auto input_3d = ggml_reshape_3d(ctx, input, input->ne[0], input->ne[1], 1);
    const auto output = ggml_conv_transpose_1d(ctx, weight, input_3d, stride, 0, 1);
    return ggml_view_2d(ctx, output, input->ne[0] * stride, output->ne[1],
        output->nb[1], padding * output->nb[0]);
}

/**
 * Decodes Parler codebook frames into PCM audio samples using the ggml DAC.
 *
 * @param base_model loaded Parler model containing the DAC weights
 * @param codes frame-major audio codebook tokens
 * @param n_frames number of aligned audio frames
 * @param n_codebooks number of tokens in each frame
 * @param out_pcm destination floating-point PCM buffer
 * @param max_pcm_samples capacity of the destination buffer
 * @return decoded sample count, or zero on an invalid input or compute failure
 * @throws std::bad_alloc when the codec cannot allocate its graph or work buffers
 */
extern "C" int32_t decode_dac(
    const llama_model* base_model,
    const int32_t* codes,
    int32_t n_frames,
    int32_t n_codebooks,
    float* out_pcm,
    int32_t max_pcm_samples) {
    if (!base_model || !codes || !out_pcm || n_frames <= 0 || n_codebooks <= 0 ||
        speech_type(base_model) != SpeechType::Codebooks) {
        return 0;
    }
    const auto* model = static_cast<const llama_model_parler_tts*>(base_model);
    if (size_t(n_codebooks) != model->codebooks.size() ||
        !model->audio_encoder_initial_w || !model->audio_encoder_final_w) return 0;

    const int64_t n_samples = static_cast<int64_t>(n_frames) * model->dac_hop_length;
    if (n_samples > max_pcm_samples) return 0;

    llama_jni::Backends backends(model->dev_output());
    llama_jni::ComputeGraph graph(backends, 4096);
    auto* ctx0 = graph.context();
    auto* t_codes = graph.input(n_frames, n_codebooks, GGML_TYPE_I32);
    auto* one_t = graph.input(1);

    ggml_tensor* lat = nullptr;
    for (int cb = 0; cb < n_codebooks; ++cb) {
        const auto& book = model->codebooks[cb];
        ggml_tensor* codebook_weights = book.weights;
        ggml_tensor* projection_weights = book.projection;
        ggml_tensor* projection_bias = book.bias;

        ggml_tensor* row_indices = ggml_view_1d(
            ctx0, t_codes, n_frames, cb * t_codes->nb[1]);
        ggml_tensor* quantized = ggml_get_rows(ctx0, codebook_weights, row_indices);
        ggml_tensor* projection_2d = ggml_reshape_2d(
            ctx0, projection_weights, projection_weights->ne[1], projection_weights->ne[2]);
        ggml_tensor* projected = ggml_mul_mat(ctx0, projection_2d, quantized);
        if (projection_bias) {
            ggml_tensor* bias_2d = ggml_reshape_2d(
                ctx0, projection_bias, projection_bias->ne[0], 1);
            projected = ggml_add(ctx0, projected, bias_2d);
        }
        projected = ggml_cont(ctx0, ggml_transpose(ctx0, projected));
        lat = lat ? ggml_add(ctx0, lat, projected) : projected;
    }

    if (!lat) return 0;

    const auto same_padding = [](const ggml_tensor* kernel, int32_t dilation) {
        return static_cast<int32_t>((kernel->ne[0] - 1) * dilation / 2);
    };
    ggml_tensor* hidden = llama_jni::conv1d(
        ctx0, lat, model->audio_encoder_initial_w, model->audio_encoder_initial_b,
        1, same_padding(model->audio_encoder_initial_w, 1), 1);
    for (const auto& block : model->dac_blocks) {
        hidden = build_snake1d(ctx0, hidden, block.alpha, one_t);

        hidden = build_dac_upsample(ctx0, hidden, block.weight, block.stride, block.padding, backends.gpu.get());
        ggml_tensor* bias = ggml_reshape_2d(ctx0, block.bias, 1, block.bias->ne[0]);
        hidden = ggml_add(ctx0, hidden, bias);

        // DAC triples the dilation for successive residual units.
        constexpr int32_t dilation_multiplier = 3;
        int32_t dilation = 1;
        for (const auto& residual : block.residuals) {
            ggml_tensor* residual_input = hidden;
            hidden = build_snake1d(ctx0, hidden, residual.init_alpha, one_t);
            hidden = llama_jni::conv1d(
                ctx0, hidden, residual.init_w, residual.init_b,
                1, same_padding(residual.init_w, dilation), dilation);
            hidden = build_snake1d(ctx0, hidden, residual.final_alpha, one_t);
            hidden = llama_jni::conv1d(
                ctx0, hidden, residual.final_w, residual.final_b,
                1, same_padding(residual.final_w, 1), 1);
            hidden = ggml_add(ctx0, residual_input, hidden);
            dilation *= dilation_multiplier;
        }
    }

    hidden = build_snake1d(ctx0, hidden, model->audio_encoder_final_alpha, one_t);
    ggml_tensor* output = llama_jni::conv1d(
        ctx0, hidden, model->audio_encoder_final_w, model->audio_encoder_final_b,
        1, same_padding(model->audio_encoder_final_w, 1), 1);
    output = ggml_tanh(ctx0, output);
    graph.output(output);
    graph.allocate();

    const float one_value = 1.0f;
    ggml_backend_tensor_set(one_t, &one_value, 0, sizeof(float));
    std::vector<int32_t> codes_channel_major(
        static_cast<size_t>(n_frames) * static_cast<size_t>(n_codebooks));
    for (int32_t cb = 0; cb < n_codebooks; ++cb) {
        for (int32_t frame = 0; frame < n_frames; ++frame) {
            codes_channel_major[static_cast<size_t>(cb) * n_frames + frame] =
                codes[static_cast<size_t>(frame) * n_codebooks + cb];
        }
    }
    ggml_backend_tensor_set(t_codes, codes_channel_major.data(), 0,
        codes_channel_major.size() * sizeof(int32_t));

    if (!graph.compute()) return 0;

    const int32_t actual_samples = static_cast<int32_t>(
        std::min<int64_t>(ggml_nelements(output), n_samples));
    ggml_backend_tensor_get(output, out_pcm, 0,
        static_cast<size_t>(actual_samples) * sizeof(float));
    return actual_samples;
}

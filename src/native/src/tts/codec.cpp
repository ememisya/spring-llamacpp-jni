/**
 * @file codec.cpp
 * Decodes Parler audio codebook frames through the ggml DAC graph.
 */

#include "llama_jni_internal.hpp"
#include "models/models.h"

#include <algorithm>
#include <cstdint>
#include <vector>

namespace {

/**
 * Builds a 1D convolution from [length, channels-in] to [length-out, channels-out].
 *
 * @param ctx0 graph-building context
 * @param x input tensor with shape [length, channels-in]
 * @param w convolution weights with shape [kernel, channels-in, channels-out]
 * @param b optional output-channel bias
 * @param stride convolution stride
 * @param pad convolution padding
 * @param dilation convolution dilation
 * @return convolution output tensor
 */
ggml_tensor* build_conv1d_ncl(
    ggml_context* ctx0,
    ggml_tensor* x,
    ggml_tensor* w,
    ggml_tensor* b,
    int32_t stride,
    int32_t pad,
    int32_t dilation) {
    ggml_tensor* x3 = ggml_reshape_3d(ctx0, x, x->ne[0], x->ne[1], 1);
    ggml_tensor* y3 = ggml_conv_1d(ctx0, w, x3, stride, pad, dilation);
    ggml_tensor* y2 = ggml_reshape_2d(ctx0, y3, y3->ne[0], y3->ne[1]);
    if (b) {
        ggml_tensor* b2 = ggml_reshape_2d(ctx0, b, 1, b->ne[0]);
        y2 = ggml_add(ctx0, y2, b2);
    }
    return y2;
}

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

/**
 * Decodes Parler codebook frames into PCM audio samples using the ggml DAC.
 *
 * The decoder graph and backend schedule match the model-side implementation;
 * this wrapper keeps codec execution in the JNI adapter library.
 *
 * @param base_model loaded Parler model containing the DAC weights
 * @param codes frame-major audio codebook tokens
 * @param n_frames number of aligned audio frames
 * @param n_codebooks number of tokens in each frame
 * @param out_pcm destination floating-point PCM buffer
 * @param max_pcm_samples capacity of the destination buffer
 * @return decoded sample count, or zero when decoding fails
 */
extern "C" int32_t parler_tts_decode_dac(
    const llama_model* base_model,
    const int32_t* codes,
    int32_t n_frames,
    int32_t n_codebooks,
    float* out_pcm,
    int32_t max_pcm_samples) {
    if (!base_model || !codes || !out_pcm || n_frames <= 0 || n_codebooks <= 0 ||
        !is_parler_tts(base_model)) {
        return 0;
    }
    const auto* model = static_cast<const llama_model_parler_tts*>(base_model);
    if (!model->audio_encoder_initial_w || !model->audio_encoder_final_w) return 0;

    // The decoder kernels [16, 16, 8, 4] use strides [8, 8, 4, 2].
    constexpr int64_t hop_len = 512;
    const int64_t n_samples = static_cast<int64_t>(n_frames) * hop_len;
    if (n_samples > max_pcm_samples) return 0;

    ggml_backend_t cpu_backend = ggml_backend_cpu_init();
    if (!cpu_backend) return 0;

    ggml_backend_t gpu_backend = nullptr;
    ggml_backend_dev_t output_dev = model->dev_output();
    if (output_dev && ggml_backend_dev_type(output_dev) != GGML_BACKEND_DEVICE_TYPE_CPU) {
        gpu_backend = ggml_backend_dev_init(output_dev, nullptr);
    }

    std::vector<ggml_backend_t> backends;
    if (gpu_backend) backends.push_back(gpu_backend);
    backends.push_back(cpu_backend);
    ggml_backend_sched_t sched = ggml_backend_sched_new(
        backends.data(), nullptr, static_cast<int>(backends.size()), 4096, false, true);
    if (!sched) {
        if (gpu_backend) ggml_backend_free(gpu_backend);
        ggml_backend_free(cpu_backend);
        return 0;
    }
    auto free_backends = [&]() {
        ggml_backend_sched_free(sched);
        if (gpu_backend) ggml_backend_free(gpu_backend);
        ggml_backend_free(cpu_backend);
    };

    ggml_init_params params = {
        /* .mem_size   = */ 64 * 1024 * 1024,
        /* .mem_buffer = */ nullptr,
        /* .no_alloc   = */ true,
    };
    ggml_context* ctx0 = ggml_init(params);
    if (!ctx0) {
        free_backends();
        return 0;
    }

    ggml_cgraph* graph = ggml_new_graph_custom(ctx0, 4096, false);
    ggml_tensor* t_codes = ggml_new_tensor_2d(ctx0, GGML_TYPE_I32, n_frames, n_codebooks);
    ggml_set_input(t_codes);
    ggml_tensor* one_t = ggml_new_tensor_1d(ctx0, GGML_TYPE_F32, 1);
    ggml_set_input(one_t);

    ggml_tensor* lat = nullptr;
    const int codebook_count = std::min<int>(n_codebooks, 9);
    for (int cb = 0; cb < codebook_count; ++cb) {
        ggml_tensor* codebook_weights = model->quantizer_cb_w[cb];
        ggml_tensor* projection_weights = model->quantizer_proj_w[cb];
        ggml_tensor* projection_bias = model->quantizer_proj_b[cb];
        if (!codebook_weights || !projection_weights) continue;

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

    if (!lat) {
        ggml_free(ctx0);
        free_backends();
        return 0;
    }

    ggml_tensor* hidden = build_conv1d_ncl(
        ctx0, lat, model->audio_encoder_initial_w,
        model->audio_encoder_initial_b, 1, 3, 1);
    constexpr int64_t strides[4] = {8, 8, 4, 2};
    constexpr int32_t residual_dilations[3] = {1, 3, 9};
    for (int block = 1; block <= 4; ++block) {
        const int index = block - 1;
        const int64_t stride = strides[index];
        hidden = build_snake1d(ctx0, hidden, model->dec_block_alpha[index], one_t);

        ggml_tensor* hidden_3d = ggml_reshape_3d(
            ctx0, hidden, hidden->ne[0], hidden->ne[1], 1);
        ggml_tensor* kernel = model->dec_block_w[index];
        ggml_tensor* upsampled = ggml_conv_transpose_1d(
            ctx0, kernel, hidden_3d, static_cast<int>(stride), 0, 1);
        const int64_t target_len = hidden_3d->ne[0] * stride;
        const int64_t crop_left = (upsampled->ne[0] - target_len) / 2;
        hidden = ggml_view_2d(ctx0, upsampled, target_len, upsampled->ne[1],
            upsampled->nb[1], crop_left * upsampled->nb[0]);
        if (model->dec_block_b[index]) {
            ggml_tensor* bias = ggml_reshape_2d(
                ctx0, model->dec_block_b[index], 1, model->dec_block_b[index]->ne[0]);
            hidden = ggml_add(ctx0, hidden, bias);
        }

        for (int residual = 0; residual < 3; ++residual) {
            const int32_t dilation = residual_dilations[residual];
            ggml_tensor* residual_input = hidden;
            hidden = build_snake1d(
                ctx0, hidden, model->res_init_alpha[index][residual], one_t);
            hidden = build_conv1d_ncl(
                ctx0, hidden, model->res_init_w[index][residual],
                model->res_init_b[index][residual], 1, 3 * dilation, dilation);
            hidden = build_snake1d(
                ctx0, hidden, model->res_final_alpha[index][residual], one_t);
            hidden = build_conv1d_ncl(
                ctx0, hidden, model->res_final_w[index][residual],
                model->res_final_b[index][residual], 1, 0, 1);
            hidden = ggml_add(ctx0, residual_input, hidden);
        }
    }

    hidden = build_snake1d(ctx0, hidden, model->audio_encoder_final_alpha, one_t);
    ggml_tensor* output = build_conv1d_ncl(
        ctx0, hidden, model->audio_encoder_final_w,
        model->audio_encoder_final_b, 1, 3, 1);
    output = ggml_tanh(ctx0, output);
    ggml_set_output(output);
    ggml_build_forward_expand(graph, output);
    if (!ggml_backend_sched_alloc_graph(sched, graph)) {
        ggml_free(ctx0);
        free_backends();
        return 0;
    }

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

    if (ggml_backend_sched_graph_compute(sched, graph) != GGML_STATUS_SUCCESS) {
        ggml_free(ctx0);
        free_backends();
        return 0;
    }

    const int32_t actual_samples = static_cast<int32_t>(
        std::min<int64_t>(ggml_nelements(output), n_samples));
    ggml_backend_sched_synchronize(sched);
    ggml_backend_tensor_get(output, out_pcm, 0,
        static_cast<size_t>(actual_samples) * sizeof(float));
    ggml_free(ctx0);
    free_backends();
    return actual_samples;
}

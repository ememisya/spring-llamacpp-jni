#pragma once

#include "llama_jni_internal.hpp"

/**
 * Decodes frame-major Parler codebooks through the model's DAC weights.
 *
 * @param model loaded Parler model
 * @param codes frame-major codebook token IDs
 * @param n_frames number of codebook frames
 * @param n_codebooks codebook count per frame
 * @param out_pcm destination PCM buffer
 * @param max_pcm_samples destination buffer capacity
 * @return number of samples written, or zero on invalid input/failure
 */
extern "C" int32_t decode_dac(
    const llama_model* model, const int32_t* codes, int32_t n_frames,
    int32_t n_codebooks, float* out_pcm, int32_t max_pcm_samples);

/** Builds one DAC upsampling layer. A null backend selects direct convolution. */
ggml_tensor* build_dac_upsample(
    ggml_context* ctx,
    ggml_tensor* input,
    ggml_tensor* weight,
    int32_t stride,
    int32_t padding,
    ggml_backend_t matrix_backend
);

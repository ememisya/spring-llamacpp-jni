#include "flow.hpp"

namespace llama_jni::tts {

namespace {
constexpr int channels = 512;
}

// The time inputs of the single Euler step are 0 and 1. Each has its own learned embedding.
Tensor Flow::time_embedding(int index) {
    const auto prefix = "a.gen.flow.time." + std::to_string(index);
    auto angle = ggml_scale(ctx, weight(prefix + ".freqs", 128), float(index));
    auto table = ggml_concat(ctx, ggml_cos(ctx, angle), ggml_sin(ctx, angle), 0);
    auto up = ggml_silu(ctx, linear(table, prefix + ".up", channels));
    auto value = linear(up, prefix + ".down", channels);
    // The model divides the uncentered vector by its sample standard deviation.
    auto delta = ggml_sub(ctx, value, ggml_mean(ctx, value));
    auto variance = ggml_scale_bias(ctx, ggml_mean(ctx, ggml_sqr(ctx, delta)),
            float(channels) / (channels - 1), 1e-5f);
    return ggml_mul(ctx, ggml_div(ctx, value, ggml_sqrt(ctx, variance)), weight(prefix + ".norm", channels));
}

Tensor Flow::modulate(Tensor x, Tensor parameters) {
    auto shift = ggml_view_1d(ctx, parameters, channels, 0);
    auto scale = ggml_view_1d(ctx, parameters, channels, channels * sizeof(float));
    return ggml_add(ctx, ggml_mul(ctx, x, ggml_scale_bias(ctx, scale, 1, 1)), shift);
}

Flow::Flow(AudioProjector & model, int latent_size) : WeightedGraph(model.backends, model.weights.tensors, model.checkpoint) {
    hidden = input(model.weights.width);
    noise = input(latent_size);
    score = linear(hidden, "a.gen.out_eos", 1);
    output(score);

    auto time = ggml_scale(ctx, ggml_add(ctx, time_embedding(0), time_embedding(1)), 0.5f);
    auto condition = linear(hidden, "a.gen.flow.cond_embd", channels);
    auto control = ggml_silu(ctx, ggml_add(ctx, condition, time));
    auto x = linear(noise, "a.gen.flow.input_proj", channels);
    for (int i = 0; i < 6; ++i) {
        const auto prefix = "a.gen.flow.blk." + std::to_string(i);
        auto params = linear(control, prefix + ".ada", 3 * channels);
        auto gate = ggml_view_1d(ctx, params, channels, 2 * channels * sizeof(float));
        auto h = modulate(norm(x, prefix + ".norm", 1e-6f), params);
        h = ggml_silu(ctx, linear(h, prefix + ".up", channels));
        x = ggml_add(ctx, x, ggml_mul(ctx, gate, linear(h, prefix + ".down", channels)));
    }
    auto params = linear(control, "a.gen.flow.final.ada", 2 * channels);
    auto velocity = linear(modulate(ggml_norm(ctx, x, 1e-6f), params), "a.gen.flow.final.proj", latent_size);
    latent = ggml_add(ctx, noise, velocity);
    feedback = linear(latent, "a.gen.input_linear", model.weights.width, false);
    output(latent);
    output(feedback);
    prepare();
}

bool Flow::step(const float * state, const float * random, float * frame, float * next) {
    ggml_backend_tensor_set(hidden, state, 0, ggml_nbytes(hidden));
    ggml_backend_tensor_set(noise, random, 0, ggml_nbytes(noise));
    run();
    float eos;
    ggml_backend_tensor_get(score, &eos, 0, sizeof(eos));
    ggml_backend_tensor_get(latent, frame, 0, ggml_nbytes(latent));
    ggml_backend_tensor_get(feedback, next, 0, ggml_nbytes(feedback));
    return eos > -4.0f;
}

} // namespace llama_jni::tts

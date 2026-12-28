#pragma once

#include "tts/conditioning/projector.hpp"

namespace llama_jni::tts {

// Both directions use the same causal SEANet operations and sliding-window transformer.
class Mimi : private WeightedGraph {
    static constexpr int window = 16;
    static constexpr int history = 249;
    const int width;
    const bool encoding;
    const int frames;
    Tensor samples, positions, mask, first, result;
    std::vector<std::pair<Tensor, Tensor>> state;

    Tensor remember(Tensor previous, Tensor next);
    Tensor prepend(Tensor x, int count, int axis, bool repeat_first = false);
    Tensor conv(Tensor x, const std::string & name, int kernel, int channels, int stride = 1, bool resample = false);
    Tensor upsample(Tensor x, const std::string & name, int stride, int channels, bool depthwise = false);
    Tensor residual(Tensor x, const std::string & name);
    Tensor transformer(Tensor x, const std::string & prefix);
    Tensor encode();
    Tensor decode();
public:
    static constexpr int sample_rate = 24000;
    static constexpr int frame_samples = 1920;
    static constexpr int latent_size = 32;

    Mimi(AudioProjector & model, bool encoding, int count);
    std::vector<float> process(const std::vector<float> & data);
};

} // namespace llama_jni::tts

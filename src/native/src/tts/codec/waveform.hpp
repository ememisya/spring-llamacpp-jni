#pragma once

#include "tts/generation/transformer.hpp"

namespace llama_jni::tts {

using AudioCodes = std::array<int32_t, 16>;

// Fixed-size graphs bound the scratch space even for long utterances.
class WaveformDecoder : private AudioTransformer {
    static constexpr int window = 72;
    static constexpr int samples_per_frame = 1920;
    const int frames;
    Tensor codes, pcm;
    std::vector<std::pair<Tensor, Tensor>> history;

    Tensor transpose(Tensor x);
    Tensor remember(Tensor x) override;
    Tensor prepend(Tensor x, int length);
    Tensor convolution(Tensor x, const std::string & name, int size, int channels, int dilation = 1);
    Tensor upsample(Tensor x, const std::string & name, int stride, int channels, bool overlap);
    Tensor activate(Tensor x, const std::string & name);
    Tensor dequantize();
public:
    WaveformDecoder(AudioProjector & audio, int count);
    std::vector<float> decode(const std::vector<AudioCodes> & sequence);
};

} // namespace llama_jni::tts

#pragma once

#include "tts/conditioning/projector.hpp"

namespace llama_jni::tts {

// Both residual prediction and waveform reconstruction use causal attention.
// They differ in how long keys and values live and how they are updated.
class AudioTransformer : protected WeightedGraph {
    virtual Tensor remember(Tensor rows) = 0;
protected:
    Tensor positions, mask;

    explicit AudioTransformer(AudioProjector & audio)
        : WeightedGraph(audio.backends, audio.weights.tensors, audio.checkpoint) {}
    Tensor transform(Tensor x, const std::string & prefix, bool predictor);
};

} // namespace llama_jni::tts

#pragma once

#include "tts/conditioning/projector.hpp"

namespace llama_jni::tts {

class Flow : private WeightedGraph {
    Tensor hidden, noise, score, latent, feedback;
    Tensor time_embedding(int index);
    Tensor modulate(Tensor x, Tensor parameters);
public:
    Flow(AudioProjector & model, int latent_size);
    bool step(const float * state, const float * random, float * frame, float * next);
};

} // namespace llama_jni::tts

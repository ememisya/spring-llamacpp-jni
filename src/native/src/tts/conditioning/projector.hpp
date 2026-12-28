#pragma once

#include "util/graph.hpp"

namespace llama_jni::tts {

// The loader owns these weights for as long as the speech stage is resident.
struct ProjectorWeights {
    SpeechType type;
    int width;
    std::string variant;
    std::vector<float> voice;
    GraphWeights tensors;

    ProjectorWeights(SpeechType type, const std::string & path, bool offload, const InferenceCheckpoint & checkpoint);
};

// Each clip gets its own streams, mutable caches and cancellation callback.
struct AudioProjector {
    const ProjectorWeights & weights;
    Backends backends;
    InferenceCheckpoint checkpoint;

    AudioProjector(const ProjectorWeights & shared, const InferenceCheckpoint & checkpoint)
        : weights(shared), backends(shared.tensors.device), checkpoint(checkpoint) {}
};

std::vector<float> speaker_vector(AudioProjector & model, const std::vector<uint8_t> & sample);
std::vector<float> speaker_embeddings(AudioProjector & model, const std::vector<uint8_t> & sample);

} // namespace llama_jni::tts

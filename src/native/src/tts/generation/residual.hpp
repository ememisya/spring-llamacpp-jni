#pragma once

#include "tts/conditioning/projector.hpp"

namespace llama_jni {

std::vector<float> generate_residual_pcm(llama_context * context, const std::string & text,
        const tts::ProjectorWeights & projector, const std::vector<uint8_t> & speaker,
        int seed, int max_frames, const InferenceCheckpoint & checkpoint);

} // namespace llama_jni

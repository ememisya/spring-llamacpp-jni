#pragma once

#include "tts/conditioning/projector.hpp"

namespace llama_jni {

// Pocket's flow model emits continuous audio frames, not Parler codebook tokens.
std::vector<float> generate_continuous_pcm(llama_context * context, const std::string & text,
        const tts::ProjectorWeights & projector, const std::vector<uint8_t> & speaker,
        int seed, int max_frames, const InferenceCheckpoint & checkpoint);

} // namespace llama_jni

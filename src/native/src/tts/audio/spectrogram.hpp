#pragma once

#include <vector>

namespace llama_jni::tts {

// 24 kHz mono PCM to 128 Slaney mel bands per 256-sample hop.
std::vector<float> log_mel_spectrogram(const std::vector<float> & pcm);

} // namespace llama_jni::tts

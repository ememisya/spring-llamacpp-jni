#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace llama_jni {
// Decode and resample at most max_samples mono samples. Framing belongs to the codec.
std::vector<float> decode_mono(const std::vector<uint8_t> & bytes, int sample_rate, size_t max_samples);
} // namespace llama_jni

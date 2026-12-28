#include "decoder.hpp"
#include <stdexcept>

// Use the WAV and MP3 decoders and sample-rate conversion already bundled with llama.cpp.
#define MA_NO_DEVICE_IO
#define MA_NO_ENGINE
#define MA_NO_NODE_GRAPH
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_GENERATION
#define MA_NO_ENCODING
#define MA_NO_FLAC
#define MINIAUDIO_IMPLEMENTATION
#include "vendor/miniaudio/miniaudio.h"

namespace llama_jni {

std::vector<float> decode_mono(const std::vector<uint8_t> & bytes, int sample_rate, size_t max_samples) {
    if (sample_rate <= 0 || !max_samples) throw std::invalid_argument("Invalid audio output dimensions");
    std::vector<float> pcm(max_samples);
    ma_decoder decoder;
    auto config = ma_decoder_config_init(ma_format_f32, 1, sample_rate);
    if (ma_decoder_init_memory(bytes.data(), bytes.size(), &config, &decoder) != MA_SUCCESS) {
        throw std::invalid_argument("Expected a WAV or MP3 voice sample");
    }
    ma_uint64 count = 0;
    auto status = ma_decoder_read_pcm_frames(&decoder, pcm.data(), pcm.size(), &count);
    ma_decoder_uninit(&decoder);
    if ((status != MA_SUCCESS && status != MA_AT_END) || !count) {
        throw std::invalid_argument("Invalid voice sample");
    }
    pcm.resize(count);
    return pcm;
}

} // namespace llama_jni

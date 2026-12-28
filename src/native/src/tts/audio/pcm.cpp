#include "pcm.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace {

/**
 * Converts one normalized float sample into a signed PCM value.
 *
 * @param sample normalized audio sample
 * @return sample clamped and scaled to signed 16-bit PCM
 */
int16_t to_pcm_s16(float sample) {
    const float value = std::max(-1.0f, std::min(1.0f, sample));
    return static_cast<int16_t>(value < 0 ? value * 32768.0f : value * 32767.0f);
}

/**
 * Converts float samples into little-endian signed 16-bit PCM bytes.
 *
 * @param pcm source floating-point audio samples
 * @param count number of samples to convert
 * @param bytes destination for the encoded PCM
 */
void append_pcm_s16le(const float* pcm, size_t count, std::vector<uint8_t>& bytes) {
    const size_t offset = bytes.size();
    bytes.resize(offset + count * sizeof(int16_t));
    for (size_t i = 0; i < count; ++i) {
        const uint16_t sample = static_cast<uint16_t>(to_pcm_s16(pcm[i]));
        bytes[offset + i * 2] = static_cast<uint8_t>(sample & 0xff);
        bytes[offset + i * 2 + 1] = static_cast<uint8_t>(sample >> 8);
    }
}

/**
 * Appends one base64 group for up to three bytes.
 *
 * @param bytes source byte sequence
 * @param index first byte index for this group
 * @param alphabet base64 character table
 * @param output destination string
 */
void append_base64_group(
        const std::vector<uint8_t>& bytes, size_t index,
        const char* alphabet, std::string& output);

/**
 * Encodes a byte vector using the base64 alphabet and padding.
 *
 * @param bytes source bytes
 * @return base64-encoded string
 */
std::string base64_encode(const std::vector<uint8_t>& bytes) {
    static constexpr char alphabet[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string output;
    output.reserve(((bytes.size() + 2) / 3) * 4);
    for (size_t i = 0; i < bytes.size(); i += 3) append_base64_group(bytes, i, alphabet, output);
    return output;
}

/**
 * Encodes one group of up to three bytes into base64 characters.
 *
 * @param bytes source byte sequence
 * @param index first byte index for this group
 * @param alphabet base64 character table
 * @param output destination string
 */
void append_base64_group(
        const std::vector<uint8_t>& bytes, size_t index,
        const char* alphabet, std::string& output) {
    const uint32_t word = (static_cast<uint32_t>(bytes[index]) << 16) |
        (index + 1 < bytes.size() ? static_cast<uint32_t>(bytes[index + 1]) << 8 : 0) |
        (index + 2 < bytes.size() ? bytes[index + 2] : 0);
    output.push_back(alphabet[(word >> 18) & 0x3f]);
    output.push_back(alphabet[(word >> 12) & 0x3f]);
    output.push_back(index + 1 < bytes.size() ? alphabet[(word >> 6) & 0x3f] : '=');
    output.push_back(index + 2 < bytes.size() ? alphabet[word & 0x3f] : '=');
}

} // namespace

/**
 * Converts float PCM samples into base64-encoded signed 16-bit little-endian audio.
 * @param pcm source floating-point audio
 * @param n_samples number of samples
 * @return base64-encoded PCM bytes
 */
std::string pcm_f32_to_base64_s16le(const float* pcm, size_t n_samples) {
    if (!pcm || !n_samples) return {};
    std::vector<uint8_t> bytes;
    append_pcm_s16le(pcm, n_samples, bytes);
    return base64_encode(bytes);
}

void trim_clip_silence(std::vector<float>& pcm, size_t sample_rate) {
    if (pcm.empty()) return;
    const size_t samplesPerFrame = std::max<size_t>(1, sample_rate / 100);
    constexpr size_t edgeFrames = 8;
    constexpr size_t pauseFrames = 25;
    std::vector<float> rms;
    for (size_t offset = 0; offset < pcm.size(); offset += samplesPerFrame) {
        const auto count = std::min(samplesPerFrame, pcm.size() - offset);
        double squared = 0.0;
        for (size_t i = 0; i < count; ++i) squared += pcm[offset + i] * pcm[offset + i];
        rms.push_back(static_cast<float>(std::sqrt(squared / count)));
    }
    auto ranked = rms;
    const auto floor = ranked.begin() + (ranked.size() - 1) * 15 / 100;
    std::nth_element(ranked.begin(), floor, ranked.end());
    const float threshold = std::clamp(*floor * 2.5f, 0.008f, 0.025f);
    size_t written = 0;
    for (size_t frame = 0; frame < rms.size();) {
        const auto start = frame++;
        size_t keep = 1;
        if (rms[start] <= threshold) {
            while (frame < rms.size() && rms[frame] <= threshold) ++frame;
            keep = std::min(frame - start, start == 0 || frame == rms.size() ? edgeFrames : pauseFrames);
        }
        // Retain the quiet frames next to speech at the leading edge. At internal
        // pauses retain both sides so the removed samples are from the quiet middle.
        if (start > 0 && frame < rms.size() && keep < frame - start) {
            const size_t left = keep / 2 * samplesPerFrame;
            std::memmove(pcm.data() + written, pcm.data() + start * samplesPerFrame, left * sizeof(float));
            written += left;
            keep -= keep / 2;
        }
        const auto source = (frame == rms.size() ? start : frame - keep) * samplesPerFrame;
        const auto length = std::min(keep * samplesPerFrame, pcm.size() - source);
        std::memmove(pcm.data() + written, pcm.data() + source, length * sizeof(float));
        written += length;
    }
    pcm.resize(written);
}

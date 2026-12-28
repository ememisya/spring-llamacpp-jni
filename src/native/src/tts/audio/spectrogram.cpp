#include "spectrogram.hpp"
#include <algorithm>
#include <array>
#include <complex>
#include <stdexcept>

namespace llama_jni::tts {
namespace {

constexpr int size = 1024, hop = 256, bands = 128;
constexpr float tau = 6.28318530718f;
using Complex = std::complex<float>;

void fft(std::array<Complex, size> & signal) {
    for (int i = 1, j = 0; i < size; ++i) {
        int bit = size / 2;
        while (j & bit) {
            j ^= bit;
            bit >>= 1;
        }
        j |= bit;
        if (i < j) std::swap(signal[i], signal[j]);
    }
    for (int half = 1; half < size; half *= 2) {
        auto step = std::polar(1.f, -tau / (2 * half));
        for (int start = 0; start < size; start += 2 * half) {
            Complex phase(1);
            for (int i = start; i < start + half; ++i) {
                auto odd = phase * signal[i + half];
                signal[i + half] = signal[i] - odd;
                signal[i] += odd;
                phase *= step;
            }
        }
    }
}

} // namespace

std::vector<float> log_mel_spectrogram(const std::vector<float> & pcm) {
    const int frames = pcm.size() / hop;
    if (frames < 5) throw std::invalid_argument("Voice sample is too short");
    std::array<float, bands + 2> hz;
    const float log_step = std::log(6.4f) / 27;
    for (int i = 0; i < bands + 2; ++i) {
        const float mel = (15 + std::log(12.f) / log_step) * i / (bands + 1);
        hz[i] = mel < 15 ? mel * (1000.f / 15) : 1000 * std::exp((mel - 15) * log_step);
    }
    std::array<float, size> hann;
    for (int i = 0; i < size; ++i) hann[i] = .5f - .5f * std::cos(tau * i / size);
    std::vector<float> result(frames * bands);
    for (int frame = 0; frame < frames; ++frame) {
        std::array<Complex, size> signal;
        for (int i = 0; i < size; ++i) {
            int j = std::abs(frame * hop + i - (size - hop) / 2);
            if (j >= int(pcm.size())) j = 2 * int(pcm.size()) - 2 - j;
            signal[i] = hann[i] * pcm[j];
        }
        fft(signal);
        constexpr float bin = 24000.f / size;
        for (int i = 0; i < bands; ++i) {
            const float a = hz[i], b = hz[i + 1], c = hz[i + 2];
            float sum = 0;
            for (int j = int(a / bin) + 1; j <= size / 2 && j * bin < c; ++j) {
                float gain = std::min((j * bin - a) / (b - a), (c - j * bin) / (c - b));
                sum += gain * std::sqrt(std::norm(signal[j]) + 1e-9f);
            }
            result[frame * bands + i] = std::log(std::max(1e-5f, 2 * sum / (c - a)));
        }
    }
    return result;
}

} // namespace llama_jni::tts

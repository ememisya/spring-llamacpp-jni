#pragma once

#include <cstddef>
#include <string>
#include <vector>

std::string pcm_f32_to_base64_s16le(const float* pcm, size_t n_samples);

/** Trims sustained near-silence and shortens quiet sentence boundaries in place. */
void trim_clip_silence(std::vector<float>& pcm, size_t sample_rate);

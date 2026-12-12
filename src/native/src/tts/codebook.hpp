/**
 * @file codebook.hpp
 * Parler TTS delayed-codebook generation interface.
 */

#ifndef LLAMA_JNI_CODEBOOK_HPP
#define LLAMA_JNI_CODEBOOK_HPP

#include "llama_jni_internal.hpp"

#include <vector>
#include <cstdint>

/**
 * Decodes frame-major Parler codebooks through the model's DAC weights.
 *
 * @param model loaded Parler model
 * @param codes frame-major codebook token IDs
 * @param n_frames number of codebook frames
 * @param n_codebooks codebook count per frame
 * @param out_pcm destination PCM buffer
 * @param max_pcm_samples destination buffer capacity
 * @return number of samples written, or zero on invalid input/failure
 */
extern "C" int32_t parler_tts_decode_dac(
    const llama_model* model, const int32_t* codes, int32_t n_frames,
    int32_t n_codebooks, float* out_pcm, int32_t max_pcm_samples);

namespace parler_codebook {

/**
 * Samples one audio-head token with top-k, temperature, and min-p filtering.
 *
 * @param logits logits for one codebook head
 * @param vocab_size total token vocabulary size
 * @param audio_vocab_size number of ordinary audio tokens
 * @param eos_token EOS token ID
 * @param allow_eos whether EOS is legal for this head
 * @param temperature sampling temperature
 * @param min_p minimum probability relative to the peak
 * @param top_k maximum candidate count
 * @param rng_state mutable deterministic random state
 * @return sampled token ID, or a negative value for invalid input
 */
int32_t sample_head(const float* logits, int32_t vocab_size, int32_t audio_vocab_size,
    int32_t eos_token, bool allow_eos, float temperature, float min_p,
    int32_t top_k, uint64_t& rng_state);

/**
 * Aligns delayed codebook outputs into frame-major audio vectors.
 *
 * @param steps decoder steps including initial codebook delays
 * @return aligned codebook frames
 */
std::vector<std::vector<int32_t>> align_delayed_steps(
    const std::vector<std::vector<int32_t>>& steps);

/**
 * Removes the first invalid frame and all trailing frames.
 *
 * @param frames aligned audio frames to trim in place
 * @param audio_vocab_size exclusive upper bound for audio token IDs
 */
void trim_invalid_frames(
    std::vector<std::vector<int32_t>>& frames,
    int32_t audio_vocab_size);

/**
 * Flattens valid frames in frame-major order.
 *
 * @param frames aligned audio frames
 * @param codes destination flat sequence, cleared when input is invalid
 * @param audio_vocab_size exclusive upper bound for audio token IDs
 * @return true when all frames contain valid audio tokens
 */
bool flatten_valid_frames(
    const std::vector<std::vector<int32_t>>& frames,
    std::vector<int32_t>& codes, int32_t audio_vocab_size);

} // namespace parler_codebook

/** Generates and decodes Parler's delayed audio codebook sequence. */
struct ParlerCodecStreamOptions {
    int32_t play_steps = 0;
    int32_t stride = -1;
};

class ParlerCodebookGenerator final {
public:
    /**
     * Generates PCM from text and optional T5 conditioning embeddings.
     *
     * @param env JNI environment used to read request settings
     * @param params Java request containing sampling settings
     * @param ctx active Parler decoder context
     * @param model loaded Parler model
     * @param text_tokens tokenized spoken text
     * @param checkpoint optional cancellation callback
     * @param repeat_penalty repetition penalty for audio codebook tokens
     * @param stream optional codec chunk timing
     * @return decoded floating-point PCM, or an empty vector on failure
     */
    static std::vector<float> generate_pcm(
        JNIEnv* env,
        jobject params,
        llama_context* ctx,
        const llama_model* model,
        const std::vector<llama_token>& text_tokens,
        const InferenceCheckpoint& checkpoint,
        float repeat_penalty,
        ParlerCodecStreamOptions stream = {});
};

#endif // LLAMA_JNI_CODEBOOK_HPP

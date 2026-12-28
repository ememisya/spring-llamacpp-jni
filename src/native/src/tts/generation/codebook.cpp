/**
 * @file codebook.cpp
 * Parler TTS audio codebook sampling, alignment, and codec handoff.
 */

#include "codebook.hpp"
#include "tts/codec/dac.hpp"
#include "models/models.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <future>
#include <limits>
#include <random>
#include <vector>

namespace {

/**
 * Loads Parler codebook inputs into the decoder batch fields.
 *
 * @param batch destination decoder batch
 * @param n_embd model embedding width
 * @param tokens codebook token IDs for this decoder step
 * @param pos decoder position for this step
 * @return true when all batch storage is available and populated
 */
bool populate_audio_batch(
        llama_batch& batch, int32_t n_embd,
        const std::vector<int32_t>& tokens, llama_pos pos) {
    if (!batch.embd || !batch.pos || !batch.n_seq_id || !batch.seq_id || !batch.logits) return false;
    std::fill(batch.embd, batch.embd + n_embd, 0.0f);
    std::copy(tokens.begin(), tokens.end(), batch.embd);
    batch.n_tokens = 1;
    batch.pos[0] = pos;
    batch.n_seq_id[0] = 1;
    batch.seq_id[0][0] = 0;
    batch.logits[0] = 1;
    return true;
}

/**
 * Decodes one vector of Parler audio codebook tokens.
 *
 * @param ctx active Parler context
 * @param n_embd model embedding width
 * @param tokens codebook token IDs for this step
 * @param pos decoder position for this step
 * @return true when llama.cpp decodes the step successfully
 */
bool decode_audio_tokens(
        llama_context* ctx, int32_t n_embd,
        const std::vector<int32_t>& tokens, llama_pos pos) {
    if (!ctx || n_embd <= 0 || tokens.size() > size_t(n_embd)) return false;
    llama_batch batch = llama_batch_init(1, n_embd, 1);
    const bool ready = populate_audio_batch(batch, n_embd, tokens, pos);
    const bool success = ready && llama_decode(ctx, batch) == 0;
    llama_batch_free(batch);
    return success;
}


/**
 * Selects legal audio tokens and retains only the highest top-k logits.
 *
 * @param logits logits for one codebook head
 * @param vocab_size total vocabulary size for this head
 * @param audio_vocab_size number of ordinary audio tokens
 * @param eos_token EOS token ID
 * @param allow_eos whether EOS is legal for this head
 * @param top_k maximum candidate count, or nonpositive for no truncation
 * @return candidate token IDs ordered by descending logit when truncated
 */
std::vector<int32_t> audio_candidates(
        const float* logits, int32_t vocab_size, int32_t audio_vocab_size,
        int32_t eos_token, bool allow_eos, int32_t top_k) {
    std::vector<int32_t> candidates;
    for (int32_t i = 0; i < vocab_size; ++i) {
        if (i < audio_vocab_size || (allow_eos && i == eos_token)) candidates.push_back(i);
    }
    if (top_k > 0 && static_cast<int32_t>(candidates.size()) > top_k) {
        const auto end = candidates.begin() + top_k;
        std::partial_sort(candidates.begin(), end, candidates.end(),
            [logits](int32_t a, int32_t b) { return logits[a] > logits[b]; });
        candidates.resize(static_cast<size_t>(top_k));
    }
    return candidates;
}

struct CodebookDistribution {
    std::vector<float> probabilities;
    int32_t fallback = 0;
    double total = 0.0;
};

/**
 * Normalizes candidate probabilities and stores their peak probability.
 *
 * @param distribution candidate probabilities and their total weight
 * @param candidates legal token IDs whose probabilities are normalized
 */
void normalize_distribution(
        CodebookDistribution& distribution, const std::vector<int32_t>& candidates);

/**
 * Builds a numerically stable softmax distribution for audio candidates.
 *
 * @param logits logits for one codebook head
 * @param vocab_size total token vocabulary size
 * @param candidates legal token IDs to include
 * @param temperature sampling temperature
 * @return probabilities, peak probability, and fallback token
 */
CodebookDistribution codebook_distribution(
        const float* logits, int32_t vocab_size, const std::vector<int32_t>& candidates,
        float temperature) {
    CodebookDistribution result{std::vector<float>(vocab_size, 0.0f), 0, 0.0};
    float max_logit = -std::numeric_limits<float>::infinity();
    for (int32_t token : candidates) {
        if (logits[token] > max_logit) max_logit = logits[token], result.fallback = token;
    }
    const float inv_temp = temperature > 1e-5f ? 1.0f / temperature : 1.0f;
    for (int32_t token : candidates) {
        result.probabilities[token] = temperature > 1e-5f
            ? std::exp((logits[token] - max_logit) * inv_temp)
            : (logits[token] == max_logit ? 1.0f : 0.0f);
        result.total += result.probabilities[token];
    }
    if (result.total > 0.0) normalize_distribution(result, candidates);
    return result;
}

/**
 * Normalizes probabilities and records their peak for min-p filtering.
 *
 * @param distribution candidate probabilities and total weight to update
 * @param candidates legal token IDs whose probabilities are normalized
 */
void normalize_distribution(CodebookDistribution& distribution, const std::vector<int32_t>& candidates) {
    float peak = 0.0f;
    for (int32_t token : candidates) {
        auto& probability = distribution.probabilities[token];
        probability = static_cast<float>(probability / distribution.total);
        peak = std::max(peak, probability);
    }
    distribution.total = peak;
}

/**
 * Applies min-p filtering and renormalizes the remaining audio candidates.
 *
 * @param distribution candidate probabilities and peak probability
 * @param candidates legal token IDs to filter
 * @param min_p minimum probability relative to the peak
 */
void apply_min_p(
        CodebookDistribution& distribution, const std::vector<int32_t>& candidates, float min_p) {
    if (min_p <= 0.0f || min_p >= 1.0f) return;
    double total = 0.0;
    for (int32_t token : candidates) {
        float& probability = distribution.probabilities[token];
        if (probability < min_p * distribution.total) probability = 0.0f;
        total += probability;
    }
    if (total > 0.0) {
        for (int32_t token : candidates) distribution.probabilities[token] /= static_cast<float>(total);
    }
}

/**
 * Draws one token using the TTS sampler's deterministic xorshift state.
 *
 * @param distribution normalized candidate probabilities and fallback token
 * @param vocab_size total token vocabulary size
 * @param rng_state mutable random generator state
 * @return sampled token ID
 */
int32_t draw_codebook_token(
        CodebookDistribution& distribution, int32_t vocab_size, uint64_t& rng_state) {
    rng_state ^= rng_state >> 12;
    rng_state ^= rng_state << 25;
    rng_state ^= rng_state >> 27;
    const double sample = ((rng_state * 0x2545F4914F6CDD1D) >> 11)
        * (1.0 / 9007199254740992.0);
    double cumulative = 0.0;
    for (int32_t token = 0; token < vocab_size; ++token) {
        cumulative += distribution.probabilities[token];
        if (sample <= cumulative) return token;
    }
    return distribution.fallback;
}

/**
 * Samples one audio codebook head using top-k, temperature, and min-p.
 *
 * @param logits logits for one codebook head
 * @param vocab_size total token vocabulary size
 * @param audio_vocab_size number of ordinary audio tokens
 * @param eos_token EOS token ID
 * @param allow_eos whether EOS is legal for this head
 * @param temperature sampling temperature
 * @param min_p minimum probability relative to the peak
 * @param top_k maximum candidate count
 * @param rng_state mutable random generator state
 * @return sampled token ID, or a negative value for invalid inputs
 */
int32_t sample_codebook_head(
        const float* logits, int32_t vocab_size, int32_t audio_vocab_size,
        int32_t eos_token, bool allow_eos, float temperature, float min_p,
        int32_t top_k, uint64_t& rng_state) {
    if (!logits || vocab_size <= 0 || audio_vocab_size <= 0 || audio_vocab_size > vocab_size ||
            eos_token < 0 || eos_token >= vocab_size) return -1;
    const auto candidates = audio_candidates(
        logits, vocab_size, audio_vocab_size, eos_token, allow_eos, top_k);
    auto distribution = codebook_distribution(logits, vocab_size, candidates, temperature);
    if (distribution.total <= 0.0) return distribution.fallback;
    apply_min_p(distribution, candidates, min_p);
    return draw_codebook_token(distribution, vocab_size, rng_state);
}

/**
 * Removes staggered codebook delays from generated Parler token steps.
 *
 * @param steps generated decoder steps, including codebook delay positions
 * @return frame-aligned codebook token vectors
 */
std::vector<std::vector<int32_t>> unshift_delayed_codebooks(
        const std::vector<std::vector<int32_t>>& steps) {
    if (steps.empty() || steps.front().empty()) return {};
    const size_t n_codebooks = steps.front().size();
    if (steps.size() < n_codebooks || std::any_of(steps.begin(), steps.end(),
            [n_codebooks](const auto& step) { return step.size() != n_codebooks; })) return {};
    const size_t frames = steps.size() - n_codebooks + 1;
    std::vector<std::vector<int32_t>> aligned(frames, std::vector<int32_t>(n_codebooks));
    for (size_t cb = 0; cb < n_codebooks; ++cb)
        for (size_t frame = 0; frame < frames; ++frame) aligned[frame][cb] = steps[frame + cb][cb];
    return aligned;
}

/**
 * Flattens aligned audio frames and rejects any invalid codebook value.
 *
 * @param frames aligned frames of audio codebook tokens
 * @param codes destination flat codebook token sequence
 * @return true when all frames contain valid tokens and output is nonempty
 */
bool flatten_valid_audio_codes(
        const std::vector<std::vector<int32_t>>& frames,
        std::vector<int32_t>& codes, int32_t audio_vocab_size) {
    codes.clear();
    if (frames.empty() || frames.front().empty()) return false;
    const size_t n_codebooks = frames.front().size();
    for (const auto& frame : frames) {
        if (frame.size() != n_codebooks) return false;
        for (int32_t token : frame) {
            if (token < 0 || token >= audio_vocab_size) return false;
        }
    }
    codes.reserve(frames.size() * n_codebooks);
    for (const auto& frame : frames) {
        codes.insert(codes.end(), frame.begin(), frame.end());
    }
    return !codes.empty();
}

/**
 * Decodes aligned codebook frames into PCM using the Parler DAC.
 *
 * @param model loaded Parler model containing the DAC weights
 * @param frames aligned codebook frames to decode
 * @return decoded floating-point PCM samples
 */
std::vector<float> decode_dac_frames(
        const llama_model_parler_tts* model,
        const std::vector<std::vector<int32_t>>& frames) {
    if (frames.empty() || frames.front().size() != model->codebooks.size()) return {};
    std::vector<int32_t> codes;
    if (!flatten_valid_audio_codes(frames, codes, model->audio_vocab_size)) return {};
    if (frames.size() > size_t(INT32_MAX / model->dac_hop_length)) return {};
    const int32_t max_samples = static_cast<int32_t>(frames.size()) * model->dac_hop_length;
    std::vector<float> pcm(static_cast<size_t>(max_samples));
    const int32_t decoded = decode_dac(
        model, codes.data(), static_cast<int32_t>(frames.size()),
        model->codebooks.size(), pcm.data(), max_samples);
    if (decoded <= 0) return {};
    pcm.resize(static_cast<size_t>(decoded));
    return pcm;
}

/** Bounds the distance an output sample can see into neighboring input frames. */
int64_t dac_context_samples(const llama_model_parler_tts& model) {
    const auto radius = [](const ggml_tensor* kernel, int64_t dilation) {
        return (kernel->ne[0] - 1) * dilation / 2;
    };
    int64_t reach = radius(model.audio_encoder_initial_w, 1);
    for (const auto& block : model.dac_blocks) {
        reach = reach * block.stride + std::max<int64_t>(block.padding, block.weight->ne[0] - 1 - block.padding);
        int64_t dilation = 1;
        for (const auto& residual : block.residuals) {
            reach += radius(residual.init_w, dilation) + radius(residual.final_w, 1);
            dilation *= 3;
        }
    }
    return reach + radius(model.audio_encoder_final_w, 1);
}

/** Decodes finalized windows, keeping enough adjacent frames for the convolutional codec. */
class CodecStream {
public:
    CodecStream(const llama_model_parler_tts* model, CodecStreamOptions options)
        : model(model), play_steps(options.play_steps), books(model->codebooks.size()), hop(model->dac_hop_length),
          context_frames((dac_context_samples(*model) + hop - 1) / hop),
          held_samples(std::max<int64_t>(context_frames * hop,
              options.stride >= 0 ? options.stride : std::max<int64_t>(0, play_steps - books) * hop / 6)),
          // Overlap the CPU codec and token generation. GPU decoding keeps one compute graph active at a time.
          decode_policy(!model->dev_output() || ggml_backend_dev_type(model->dev_output()) == GGML_BACKEND_DEVICE_TYPE_CPU
              ? std::launch::async : std::launch::deferred) {}

    void push(const std::vector<std::vector<int32_t>>& steps) {
        if (reached_eos || steps.size() < static_cast<size_t>(books)) return;
        const auto frame = steps.size() - books;
        for (int32_t book = 0; book < books; ++book) {
            const auto code = steps[frame + book][book];
            if (code < 0 || code >= model->audio_vocab_size) {
                codes.resize(frame * books);
                reached_eos = true;
                return;
            }
            codes.push_back(code);
        }
        // The upstream streamer's step counter includes the initial BOS input.
        const int64_t available = sample_count();
        if ((steps.size() + 1) % play_steps == 0 && available - held_samples > queued_samples) {
            queue(available - held_samples);
        }
    }

    std::vector<float> finish() {
        if (sample_count() > queued_samples) queue(sample_count());
        collect();
        return std::move(pcm);
    }

private:
    int64_t sample_count() const {
        return static_cast<int64_t>(codes.size() / books) * hop;
    }

    void collect() {
        if (!pending.valid()) return;
        auto decoded = pending.get();
        pcm.insert(pcm.end(), decoded.begin(), decoded.end());
    }

    void queue(int64_t end) {
        collect();
        const int64_t first = std::max<int64_t>(0, queued_samples / hop - context_frames);
        const int64_t last = std::min<int64_t>(sample_count() / hop, (end + hop - 1) / hop + context_frames);
        std::vector<int32_t> window(codes.begin() + first * books, codes.begin() + last * books);
        const int64_t skip = queued_samples - first * hop;
        const int64_t keep = end - queued_samples;
        pending = std::async(decode_policy, [model = model, window = std::move(window), count = last - first,
                      books = books, hop = hop, skip, keep] {
            if (count > INT32_MAX / hop) throw std::runtime_error("Parler codec chunk is too large");
            std::vector<float> samples(count * hop);
            llama_jni::with_memory_diagnostics([&] {
                const auto count_read = decode_dac(model, window.data(), count, books,
                    samples.data(), static_cast<int32_t>(samples.size()));
                if (count_read < skip + keep) throw std::runtime_error("Parler DAC chunk decoding failed");
            });
            return std::vector<float>(samples.begin() + skip, samples.begin() + skip + keep);
        });
        if (decode_policy == std::launch::deferred) collect();
        queued_samples = end;
    }

    const llama_model_parler_tts* model;
    const int32_t play_steps;
    const int32_t books;
    const int32_t hop;
    const int64_t context_frames;
    const int64_t held_samples;
    const std::launch decode_policy;
    bool reached_eos = false;
    int64_t queued_samples = 0;
    std::vector<int32_t> codes;
    std::vector<float> pcm;
    std::future<std::vector<float>> pending;
};

struct CodebookSettings {
    int32_t n_codebooks;
    int32_t head_vocab_size;
    int32_t audio_vocab_size;
    int32_t eos_token;
    int32_t bos_token;
    int32_t max_steps;
    int32_t top_k;
    float repeat_penalty;
    int32_t repeat_window;
    float temperature;
    float min_p;
    uint64_t rng_state;
};

/**
 * Loads decoder settings from the Parler model and request.
 *
 * @param env JNI environment used to read Java settings
 * @param params Java request containing sampling values
 * @param model Parler model containing generation metadata
 * @param settings destination decoder settings
 * @param repeat_penalty repetition penalty for audio codebook tokens
 */
void read_codebook_settings(
        JNIEnv* env, jobject params, const llama_model_parler_tts* model, CodebookSettings& settings,
        float repeat_penalty) {
    settings.n_codebooks = model->codebooks.size();
    settings.head_vocab_size = model->head_vocab_size;
    settings.audio_vocab_size = model->audio_vocab_size;
    settings.eos_token = model->audio_eos;
    settings.bos_token = model->audio_bos;
    settings.temperature = get_float_field(env, params, "getTemperature");
    settings.min_p = get_float_field(env, params, "getMinP");
    settings.top_k = std::max(1, get_int_field(env, params, "getTopK"));
    settings.repeat_penalty = repeat_penalty;
    settings.repeat_window = std::max(0, get_int_field(env, params, "getPenaltyLastN"));
    int32_t seed = get_int_field(env, params, "getRngSeed");
    if (seed == -1) seed = static_cast<int32_t>(std::random_device{}());
    settings.rng_state = seed ? static_cast<uint64_t>(seed) * 2685821657736338717ULL
                              : 0x9E3779B97F4A7C15ULL;
}

/** Applies repetition penalties only within each audio codebook and never to EOS. */
void penalize_repeated_audio_tokens(const CodebookSettings& settings,
        const std::vector<std::vector<int32_t>>& steps, std::vector<int32_t>& seen, float* logits) {
    const size_t first = steps.size() > static_cast<size_t>(settings.repeat_window)
        ? steps.size() - settings.repeat_window : 0;
    for (int32_t head = 0; head < settings.n_codebooks; ++head) {
        auto* scores = logits + static_cast<size_t>(head) * settings.head_vocab_size;
        std::fill(seen.begin(), seen.end(), 0);
        for (size_t i = first; i < steps.size(); ++i) {
            const auto token = steps[i][head];
            if (token < 0 || token >= settings.audio_vocab_size || token == settings.eos_token || seen[token]) continue;
            seen[token] = 1;
            scores[token] = scores[token] < 0 ? scores[token] * settings.repeat_penalty
                : scores[token] / settings.repeat_penalty;
        }
    }
}

/**
 * Samples one codebook head and advances the ordered EOS state.
 *
 * @param logits logits for all codebook heads
 * @param cb codebook index to sample
 * @param step current decoder generation step
 * @param eos_head next codebook allowed to emit EOS
 * @param settings validated Parler sampler settings
 * @param eos_seen per-codebook EOS state to update
 * @param next_eos_head next ordered EOS head to update
 * @param tokens destination tokens for the current frame
 * @param eos_count count of codebooks already emitting EOS on this step
 * @param rng_state mutable random generator state
 * @return true when this head produced a valid token
 */
bool sample_audio_head(
        const float* logits, int32_t cb, int32_t step, int32_t eos_head,
        const CodebookSettings& settings, std::vector<bool>& eos_seen,
        int32_t& next_eos_head, std::vector<int32_t>& tokens,
        int32_t& eos_count, uint64_t& rng_state) {
    if (step < cb) { tokens[cb] = -1; return true; }
    if (eos_seen[cb]) { tokens[cb] = settings.eos_token; ++eos_count; return true; }
    const float* head_logits = logits + static_cast<size_t>(cb) * settings.head_vocab_size;
    const int32_t token = sample_codebook_head(head_logits, settings.head_vocab_size,
        settings.audio_vocab_size, settings.eos_token, cb == eos_head,
        settings.temperature, settings.min_p, settings.top_k,
        rng_state);
    if (token < 0) return false;
    tokens[cb] = token;
    if (token == settings.eos_token) { eos_seen[cb] = true; ++next_eos_head; ++eos_count; }
    return true;
}

/**
 * Samples every active codebook for one decoder step.
 *
 * @param logits logits for all codebook heads
 * @param step current decoder generation step
 * @param settings validated Parler sampler settings
 * @param eos_seen per-codebook EOS state to update
 * @param next_eos_head next codebook allowed to emit EOS
 * @param tokens destination tokens for the current frame
 * @param eos_count destination count of codebooks emitting EOS
 * @param rng_state mutable random generator state
 * @return true when every active head produced a valid token
 */
bool sample_audio_frame(
        const float* logits, int32_t step, const CodebookSettings& settings,
        std::vector<bool>& eos_seen, int32_t& next_eos_head,
        std::vector<int32_t>& tokens, int32_t& eos_count,
        uint64_t& rng_state) {
    const int32_t eos_head = next_eos_head;
    for (int32_t cb = 0; cb < settings.n_codebooks; ++cb) {
        if (!sample_audio_head(logits, cb, step, eos_head, settings,
                eos_seen, next_eos_head, tokens, eos_count, rng_state)) return false;
    }
    return true;
}

/**
 * Decodes the next Parler step using staggered codebook inputs.
 *
 * @param ctx active Parler context
 * @param text_tokens encoded spoken-text tokens
 * @param n_embd model embedding width
 * @param step current audio generation step
 * @param settings validated Parler sampler settings
 * @param eos_seen per-codebook EOS state
 * @param previous tokens generated for the current frame
 * @return true when the next audio step decodes successfully
 */
bool decode_next_audio_step(
        llama_context* ctx, const std::vector<llama_token>& text_tokens,
        int32_t n_embd, int32_t step, const CodebookSettings& settings,
        const std::vector<bool>& eos_seen,
        const std::vector<int32_t>& previous) {
    std::vector<int32_t> next(settings.n_codebooks);
    for (int32_t cb = 0; cb < settings.n_codebooks; ++cb)
        next[cb] = step + 1 > cb ? (eos_seen[cb] ? settings.eos_token : previous[cb]) : settings.bos_token;
    return decode_audio_tokens(ctx, n_embd, next,
        static_cast<llama_pos>(text_tokens.size() + 1 + step));
}

/**
 * Generates delayed codebook steps until EOS, the limit, or a decode failure.
 *
 * @param ctx active Parler context
 * @param text_tokens encoded spoken-text tokens
 * @param n_embd model embedding width
 * @param settings validated Parler sampler settings
 * @return generated delayed codebook steps
 */
std::vector<std::vector<int32_t>> generate_audio_steps(
        llama_context* ctx, const std::vector<llama_token>& text_tokens,
        int32_t n_embd, const CodebookSettings& settings, const InferenceCheckpoint& checkpoint,
        CodecStream* stream = nullptr) {
    std::vector<std::vector<int32_t>> steps;
    steps.reserve(settings.max_steps);
    std::vector<bool> eos_seen(settings.n_codebooks);
    int32_t next_eos_head = 0;
    uint64_t rng_state = settings.rng_state;
    std::vector<float> adjusted;
    std::vector<int32_t> seen;
    if (settings.repeat_penalty > 1.0f && settings.repeat_window > 0) {
        adjusted.resize(static_cast<size_t>(settings.n_codebooks) * settings.head_vocab_size);
        seen.resize(settings.audio_vocab_size);
    }
    for (int32_t step = 0; step < settings.max_steps; ++step) {
        if (checkpoint) checkpoint();
        const float* logits = llama_get_logits_ith(ctx, -1);
        std::vector<int32_t> tokens(settings.n_codebooks);
        int32_t eos_count = 0;
        if (!logits) throw std::runtime_error("Parler decoder logits are unavailable");
        if (!adjusted.empty() && !steps.empty()) {
            std::copy_n(logits, adjusted.size(), adjusted.begin());
            penalize_repeated_audio_tokens(settings, steps, seen, adjusted.data());
            logits = adjusted.data();
        }
        if (!sample_audio_frame(logits, step, settings, eos_seen,
                next_eos_head, tokens, eos_count, rng_state)) {
            throw std::runtime_error("Could not sample Parler audio codebooks");
        }
        steps.push_back(tokens);
        if (stream) stream->push(steps);
        if (eos_count == settings.n_codebooks && step >= settings.n_codebooks - 1) break;
        if (step + 1 < settings.max_steps && !decode_next_audio_step(
                ctx, text_tokens, n_embd, step, settings, eos_seen, tokens)) {
            throw std::runtime_error("Could not decode the next Parler audio frame");
        }
    }
    return steps;
}

/**
 * Removes aligned frames beginning at the first non-audio token.
 *
 * @param frames aligned audio frames to trim in place
 * @param audio_vocab_size exclusive upper bound for audio token IDs
 */
void trim_invalid_audio_frames(
        std::vector<std::vector<int32_t>>& frames,
        int32_t audio_vocab_size) {
    const auto invalid = std::find_if(frames.begin(), frames.end(), [audio_vocab_size](const auto& frame) {
        return std::any_of(frame.begin(), frame.end(), [audio_vocab_size](int32_t token) {
            return token < 0 || token >= audio_vocab_size;
        });
    });
    frames.erase(invalid, frames.end());
}


} // namespace

namespace codebook {

/** Samples one audio-head token through the production sampler. */
int32_t sample_head(
        const float* logits, int32_t vocab_size, int32_t audio_vocab_size,
        int32_t eos_token, bool allow_eos, float temperature, float min_p,
        int32_t top_k, uint64_t& rng_state) {
    return sample_codebook_head(logits, vocab_size, audio_vocab_size, eos_token,
        allow_eos, temperature, min_p, top_k, rng_state);
}

/** Converts generated staggered decoder steps to frame-major codebooks. */
std::vector<std::vector<int32_t>> align_delayed_steps(
        const std::vector<std::vector<int32_t>>& steps) {
    return unshift_delayed_codebooks(steps);
}

/** Trims invalid frames using the production audio-vocabulary rule. */
void trim_invalid_frames(
        std::vector<std::vector<int32_t>>& frames,
        int32_t audio_vocab_size) {
    trim_invalid_audio_frames(frames, audio_vocab_size);
}

/** Flattens frame-major codes using the production DAC validation rule. */
bool flatten_valid_frames(
        const std::vector<std::vector<int32_t>>& frames,
        std::vector<int32_t>& codes, int32_t audio_vocab_size) {
    return flatten_valid_audio_codes(frames, codes, audio_vocab_size);
}

} // namespace codebook

/**
 * Generates Parler audio codebooks, aligns delayed heads, and decodes PCM.
 *
 * @param env JNI environment used to read request settings
 * @param params Java request containing sampling settings
 * @param ctx active Parler decoder context
 * @param model loaded Parler model
 * @param text_tokens tokenized spoken text
 * @param repeat_penalty repetition penalty for audio codebook tokens
 * @return decoded floating-point PCM
 */
std::vector<float> CodebookGenerator::generate_pcm(
    JNIEnv* env,
    jobject params,
    llama_context* ctx,
    const llama_model* model,
    const std::vector<llama_token>& text_tokens,
    const InferenceCheckpoint& checkpoint,
    float repeat_penalty,
    CodecStreamOptions stream) {
    if (!env || !params || !ctx || !model) {
        throw std::invalid_argument("Invalid Parler generation inputs");
    }
    if (!std::isfinite(repeat_penalty) || repeat_penalty < 1.0f) {
        throw std::invalid_argument("Parler repetition penalty must be finite and at least 1");
    }
    if (speech_type(model) != SpeechType::Codebooks) throw std::invalid_argument("Expected a Parler TTS model");
    const auto* parler = static_cast<const llama_model_parler_tts*>(model);
    const int32_t width = llama_model_n_embd(model);

    CodebookSettings settings{};
    read_codebook_settings(env, params, parler, settings, repeat_penalty);
    if (text_tokens.empty()) throw std::invalid_argument("Parler spoken text is empty");
    const auto context_limit = std::min<int64_t>(llama_n_ctx_seq(ctx), parler->positional_embed->ne[1]);
    const auto available_steps = context_limit - static_cast<int64_t>(text_tokens.size());
    const int32_t requested_steps = get_int_field(env, params, "getMaxTokens");
    int64_t max_steps = std::min<int64_t>(parler->max_generation, available_steps);
    if (requested_steps != 0) {
        max_steps = std::min<int64_t>(max_steps, std::max(1, requested_steps));
    }
    if (max_steps < settings.n_codebooks) {
        throw std::invalid_argument("Parler needs enough generation steps for at least one complete audio frame");
    }
    settings.max_steps = static_cast<int32_t>(max_steps);
    feed_prompt(ctx, text_tokens, checkpoint);

    std::vector<int32_t> bos(settings.n_codebooks, settings.bos_token);
    if (!decode_audio_tokens(
            ctx, width, bos, static_cast<llama_pos>(text_tokens.size()))) {
        throw std::runtime_error("Could not initialize Parler audio decoder");
    }

    if (stream.play_steps > 0 && stream.play_steps < settings.max_steps) {
        CodecStream codec(parler, stream);
        generate_audio_steps(ctx, text_tokens, width, settings, checkpoint, &codec);
        if (checkpoint) checkpoint();
        auto pcm = codec.finish();
        if (pcm.empty()) throw std::runtime_error("Parler generated no valid audio frames");
        return pcm;
    }
    auto frames = codebook::align_delayed_steps(
        generate_audio_steps(ctx, text_tokens, width, settings, checkpoint));
    codebook::trim_invalid_frames(frames, settings.audio_vocab_size);
    if (frames.empty()) throw std::runtime_error("Parler generated no valid audio frames");
    if (checkpoint) checkpoint();
    auto pcm = decode_dac_frames(parler, frames);
    if (pcm.empty()) throw std::runtime_error("Parler DAC decoding failed");
    return pcm;
}

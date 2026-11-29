/**
 * @file codebook.cpp
 * Parler TTS audio codebook sampling, alignment, and codec handoff.
 */

#include "codebook.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <limits>
#include <vector>

/**
 * Registers external T5 vectors for the requested Parler decoder context.
 *
 * @param ctx target Parler context, or null to stage vectors for its creation
 * @param embeddings row-major T5 token embeddings
 * @param n_enc number of encoded T5 tokens
 * @param n_embd embedding width for each token
 */
extern "C" void parler_tts_set_cross_embeddings(
    const llama_context* ctx,
    const float* embeddings,
    int32_t n_enc,
    int32_t n_embd);

/**
 * Clears pending cross-attention embeddings for a Parler context.
 *
 * @param ctx context whose embeddings should be cleared
 */
extern "C" void parler_tts_clear_cross_embeddings(const llama_context* ctx);

/**
 * Decodes Parler codebook frames into audio samples using the DAC.
 *
 * @param model loaded Parler model containing the DAC weights
 * @param codes flat codebook token sequence
 * @param n_frames number of aligned frames
 * @param n_codebooks codebook count per frame
 * @param out_pcm destination floating-point audio buffer
 * @param max_pcm_samples capacity of the output buffer
 * @return decoded sample count, or a nonpositive value on failure
 */
extern "C" int32_t parler_tts_decode_dac(
    const llama_model* model,
    const int32_t* codes,
    int32_t n_frames,
    int32_t n_codebooks,
    float* out_pcm,
    int32_t max_pcm_samples);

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
        const std::array<int32_t, kParlerNumCodebooks>& tokens, llama_pos pos) {
    if (!batch.embd || !batch.pos || !batch.n_seq_id || !batch.seq_id || !batch.logits) return false;
    std::fill(batch.embd, batch.embd + n_embd, 0.0f);
    for (int32_t cb = 0; cb < kParlerNumCodebooks; ++cb) batch.embd[cb] = tokens[cb];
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
bool decode_parler_audio_tokens(
        llama_context* ctx, int32_t n_embd,
        const std::array<int32_t, kParlerNumCodebooks>& tokens, llama_pos pos) {
    if (!ctx || n_embd < kParlerNumCodebooks) return false;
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
std::vector<std::array<int32_t, kParlerNumCodebooks>> unshift_delayed_codebooks(
        const std::vector<std::array<int32_t, kParlerNumCodebooks>>& steps) {
    const int32_t frames = static_cast<int32_t>(steps.size()) - (kParlerNumCodebooks - 1);
    if (frames <= 0) return {};
    std::vector<std::array<int32_t, kParlerNumCodebooks>> aligned(frames);
    for (int32_t cb = 0; cb < kParlerNumCodebooks; ++cb)
        for (int32_t frame = 0; frame < frames; ++frame) aligned[frame][cb] = steps[frame + cb][cb];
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
        const std::vector<std::array<int32_t, kParlerNumCodebooks>>& frames,
        std::vector<int32_t>& codes) {
    codes.clear();
    for (const auto& frame : frames) {
        for (int32_t token : frame) {
            if (token < 0 || token >= 1024) return false;
        }
    }
    codes.reserve(frames.size() * kParlerNumCodebooks);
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
        const llama_model* model,
        const std::vector<std::array<int32_t, kParlerNumCodebooks>>& frames) {
    if (!model || frames.empty()) return {};
    std::vector<int32_t> codes;
    if (!flatten_valid_audio_codes(frames, codes)) return {};
    const int32_t max_samples = static_cast<int32_t>(frames.size()) * 512;
    std::vector<float> pcm(static_cast<size_t>(max_samples));
    const int32_t decoded = parler_tts_decode_dac(
        model, codes.data(), static_cast<int32_t>(frames.size()),
        kParlerNumCodebooks, pcm.data(), max_samples);
    if (decoded <= 0) return {};
    pcm.resize(static_cast<size_t>(decoded));
    return pcm;
}

/**
 * Reads an unsigned integer stored as Parler model metadata text.
 *
 * @param model model containing the metadata
 * @param key metadata key to read
 * @param fallback value returned when metadata is absent or invalid
 * @return parsed metadata value or the fallback
 */
uint32_t get_parler_u32_meta(const llama_model* model, const char* key, uint32_t fallback) {
    if (!model || !key) return fallback;
    char buffer[64] = {};
    if (llama_model_meta_val_str(model, key, buffer, sizeof(buffer)) <= 0 || !buffer[0]) return fallback;
    char* end = nullptr;
    const unsigned long value = std::strtoul(buffer, &end, 10);
    return end == buffer || value > UINT32_MAX ? fallback : static_cast<uint32_t>(value);
}

struct ParlerCrossEmbeddingsGuard {
    const llama_context* ctx;
    /**
     * Clears external encoder conditioning for this request context.
     */
    ~ParlerCrossEmbeddingsGuard() { parler_tts_clear_cross_embeddings(ctx); }
};

struct ParlerSettings {
    int32_t head_vocab_size;
    int32_t audio_vocab_size;
    int32_t eos_token;
    int32_t bos_token;
    int32_t max_steps;
    int32_t top_k;
    float temperature;
    float min_p;
    uint64_t rng_state;
};

/**
 * Loads and validates decoder settings from the Parler model and request.
 *
 * @param env JNI environment used to read Java settings
 * @param params Java request containing sampling values
 * @param model Parler model containing generation metadata
 * @param settings destination decoder settings
 * @return true when all vocabulary and EOS values are valid
 */
bool read_parler_settings(
        JNIEnv* env, jobject params, const llama_model* model, ParlerSettings& settings) {
    settings.head_vocab_size = get_parler_u32_meta(model, "parler-tts.decoder.out_vocab_size", 1088);
    settings.audio_vocab_size = get_parler_u32_meta(model, "parler-tts.decoder.audio_vocab_size", 1024);
    settings.eos_token = get_parler_u32_meta(model, "audio.eos_token_id", 1024);
    settings.bos_token = get_parler_u32_meta(model, "audio.bos_token_id", 1025);
    const uint32_t max_gen = get_parler_u32_meta(model, "parler-tts.decoder.max_generation", 2580);
    settings.max_steps = std::min<int32_t>(max_gen, std::max(1, get_int_field(env, params, "getMaxTokens")));
    settings.temperature = get_float_field(env, params, "getTemperature");
    settings.min_p = get_float_field(env, params, "getMinP");
    settings.top_k = std::max(1, get_int_field(env, params, "getTopK"));
    const int32_t seed = get_int_field(env, params, "getRngSeed");
    settings.rng_state = seed ? static_cast<uint64_t>(seed) * 2685821657736338717ULL
                              : 0x9E3779B97F4A7C15ULL;
    return settings.head_vocab_size > 0 && settings.audio_vocab_size > 0 &&
        settings.audio_vocab_size <= settings.head_vocab_size &&
        settings.eos_token >= 0 && settings.eos_token < settings.head_vocab_size &&
        settings.bos_token >= 0 && settings.bos_token < settings.head_vocab_size;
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
        const ParlerSettings& settings, std::array<bool, kParlerNumCodebooks>& eos_seen,
        int32_t& next_eos_head, std::array<int32_t, kParlerNumCodebooks>& tokens,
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
        const float* logits, int32_t step, const ParlerSettings& settings,
        std::array<bool, kParlerNumCodebooks>& eos_seen, int32_t& next_eos_head,
        std::array<int32_t, kParlerNumCodebooks>& tokens, int32_t& eos_count,
        uint64_t& rng_state) {
    const int32_t eos_head = next_eos_head;
    for (int32_t cb = 0; cb < kParlerNumCodebooks; ++cb) {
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
        int32_t n_embd, int32_t step, const ParlerSettings& settings,
        const std::array<bool, kParlerNumCodebooks>& eos_seen,
        const std::array<int32_t, kParlerNumCodebooks>& previous) {
    std::array<int32_t, kParlerNumCodebooks> next{};
    for (int32_t cb = 0; cb < kParlerNumCodebooks; ++cb)
        next[cb] = step + 1 > cb ? (eos_seen[cb] ? settings.eos_token : previous[cb]) : settings.bos_token;
    return decode_parler_audio_tokens(ctx, n_embd, next,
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
std::vector<std::array<int32_t, kParlerNumCodebooks>> generate_audio_steps(
        llama_context* ctx, const std::vector<llama_token>& text_tokens,
        int32_t n_embd, const ParlerSettings& settings) {
    std::vector<std::array<int32_t, kParlerNumCodebooks>> steps;
    steps.reserve(settings.max_steps);
    std::array<bool, kParlerNumCodebooks> eos_seen{};
    int32_t next_eos_head = 0;
    uint64_t rng_state = settings.rng_state;
    for (int32_t step = 0; step < settings.max_steps; ++step) {
        const float* logits = llama_get_logits_ith(ctx, -1);
        std::array<int32_t, kParlerNumCodebooks> tokens{};
        int32_t eos_count = 0;
        if (!logits) throw std::runtime_error("Parler decoder logits are unavailable");
        if (!sample_audio_frame(logits, step, settings, eos_seen,
                next_eos_head, tokens, eos_count, rng_state)) {
            throw std::runtime_error("Could not sample Parler audio codebooks");
        }
        steps.push_back(tokens);
        if (eos_count == kParlerNumCodebooks && step >= kParlerNumCodebooks - 1) break;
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
        std::vector<std::array<int32_t, kParlerNumCodebooks>>& frames,
        int32_t audio_vocab_size) {
    const auto invalid = std::find_if(frames.begin(), frames.end(), [audio_vocab_size](const auto& frame) {
        return std::any_of(frame.begin(), frame.end(), [audio_vocab_size](int32_t token) {
            return token < 0 || token >= audio_vocab_size;
        });
    });
    frames.erase(invalid, frames.end());
}


} // namespace

namespace parler_codebook {

/** Samples one audio-head token through the production sampler. */
int32_t sample_head(
        const float* logits, int32_t vocab_size, int32_t audio_vocab_size,
        int32_t eos_token, bool allow_eos, float temperature, float min_p,
        int32_t top_k, uint64_t& rng_state) {
    return sample_codebook_head(logits, vocab_size, audio_vocab_size, eos_token,
        allow_eos, temperature, min_p, top_k, rng_state);
}

/** Converts generated staggered decoder steps to frame-major codebooks. */
std::vector<std::array<int32_t, kParlerNumCodebooks>> align_delayed_steps(
        const std::vector<std::array<int32_t, kParlerNumCodebooks>>& steps) {
    return unshift_delayed_codebooks(steps);
}

/** Trims invalid frames using the production audio-vocabulary rule. */
void trim_invalid_frames(
        std::vector<std::array<int32_t, kParlerNumCodebooks>>& frames,
        int32_t audio_vocab_size) {
    trim_invalid_audio_frames(frames, audio_vocab_size);
}

/** Flattens frame-major codes using the production DAC validation rule. */
bool flatten_valid_frames(
        const std::vector<std::array<int32_t, kParlerNumCodebooks>>& frames,
        std::vector<int32_t>& codes) {
    return flatten_valid_audio_codes(frames, codes);
}

} // namespace parler_codebook

/**
 * Generates Parler audio codebooks, aligns delayed heads, and decodes PCM.
 *
 * @param env JNI environment used to read request settings
 * @param params Java request containing sampling settings
 * @param ctx active Parler decoder context
 * @param model loaded Parler model
 * @param text_tokens tokenized spoken text
 * @param embeddings optional row-major T5 embeddings
 * @param n_enc number of encoded T5 tokens
 * @param embd_dim T5 embedding width
 * @return decoded floating-point PCM
 */
std::vector<float> ParlerCodebookGenerator::generate_pcm(
    JNIEnv* env,
    jobject params,
    llama_context* ctx,
    const llama_model* model,
    const std::vector<llama_token>& text_tokens,
    const float* embeddings,
    int32_t n_enc,
    int32_t embd_dim) {
    if (!env || !params || !ctx || !model || (embeddings && (n_enc <= 0 || embd_dim <= 0)) ||
        (!embeddings && (n_enc != 0 || embd_dim != 0))) {
        throw std::invalid_argument("Invalid Parler generation inputs");
    }
    const int32_t width = llama_model_n_embd(model);
    if (width < kParlerNumCodebooks) {
        throw std::invalid_argument("Parler model has an unsupported codebook width");
    }
    if (embeddings && embd_dim != width) {
        throw std::invalid_argument("T5 embedding width does not match Parler model");
    }

    ParlerSettings settings{};
    if (!read_parler_settings(env, params, model, settings)) {
        throw std::invalid_argument("Parler model has unsupported audio token settings");
    }
    parler_tts_set_cross_embeddings(ctx, embeddings, n_enc, embd_dim);
    const ParlerCrossEmbeddingsGuard guard{ctx};
    if (text_tokens.empty()) throw std::invalid_argument("Parler spoken text is empty");
    feed_prompt(ctx, text_tokens);

    std::array<int32_t, kParlerNumCodebooks> bos{};
    bos.fill(settings.bos_token);
    if (!decode_parler_audio_tokens(
            ctx, width, bos, static_cast<llama_pos>(text_tokens.size()))) {
        throw std::runtime_error("Could not initialize Parler audio decoder");
    }

    auto frames = parler_codebook::align_delayed_steps(
        generate_audio_steps(ctx, text_tokens, width, settings));
    parler_codebook::trim_invalid_frames(frames, settings.audio_vocab_size);
    if (frames.empty()) throw std::runtime_error("Parler generated no valid audio frames");
    auto pcm = decode_dac_frames(model, frames);
    if (pcm.empty()) throw std::runtime_error("Parler DAC decoding failed");
    return pcm;
}

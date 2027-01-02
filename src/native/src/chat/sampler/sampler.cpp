/**
 * @file sampler.cpp
 * Builds sampler chains from the Java chat settings.
 */

#include "llama_jni_internal.hpp"

#include <algorithm>
#include <string>
#include <vector>

/**
 * Checks whether vocabulary token text contains printable characters.
 *
 * @param text vocabulary token text
 * @return true when the text is printable or whitespace
 */
bool sampler_token_is_printable(const std::string& text) {
    // Vocabulary entries use UTF-8, including the SentencePiece space marker ▁.
    // Validate complete sequences so continuation bytes are accepted in context.
    for (size_t i = 0; i < text.size();) {
        const auto lead = static_cast<unsigned char>(text[i++]);
        if (lead < 0x80) {
            if (lead != 9 && lead != 10 && lead != 13 && (lead < 32 || lead == 127)) return false;
            continue;
        }
        if (lead < 0xC2 || lead > 0xF4) return false;
        const size_t remaining = lead < 0xE0 ? 1 : lead < 0xF0 ? 2 : 3;
        if (text.size() - i < remaining) return false;
        const auto second = static_cast<unsigned char>(text[i]);
        // Exclude overlong encodings, surrogate code points and values above U+10FFFF.
        if ((lead == 0xE0 && second < 0xA0) || (lead == 0xED && second >= 0xA0) ||
                (lead == 0xF0 && second < 0x90) || (lead == 0xF4 && second >= 0x90)) return false;
        for (size_t j = 0; j < remaining; ++j) {
            const auto byte = static_cast<unsigned char>(text[i++]);
            if (byte < 0x80 || byte > 0xBF) return false;
        }
    }
    return true;
}

namespace {

/**
 * Adds a negative logit bias for every token in a banned phrase.
 *
 * @param vocab model vocabulary used to tokenize the phrase
 * @param phrase phrase to discourage
 * @param biases destination token-bias list
 */
void add_phrase_biases(
        const llama_vocab* vocab,
        const std::string& phrase,
        std::vector<llama_logit_bias>& biases) {
    std::vector<llama_token> tokens(128);
    const int count = llama_tokenize(
        vocab, phrase.c_str(), static_cast<int>(phrase.size()),
        tokens.data(), static_cast<int>(tokens.size()), true, true);
    for (int i = 0; i < count; ++i) biases.push_back({tokens[i], -15.0f});
}

/**
 * Adds negative logit biases for tokens that do not represent printable text.
 *
 * @param vocab model vocabulary to inspect
 * @param vocabSize number of tokens in the vocabulary
 * @param biases destination token-bias list
 */
void add_nonprintable_biases(
        const llama_vocab* vocab,
        int vocabSize,
        std::vector<llama_logit_bias>& biases) {
    for (int id = 0; id < vocabSize; ++id) {
        const char* text = llama_vocab_get_text(vocab, id);
        if (!sampler_token_is_printable(text ? std::string(text) : std::string())) {
            biases.push_back({id, -15.0f});
        }
    }
}

/**
 * Creates the logit-bias sampler for banned phrases and nonprintable tokens.
 *
 * @param vocab model vocabulary
 * @param phrases phrases whose tokens should be discouraged
 * @return initialized logit-bias sampler
 */
llama_sampler* create_ban_sampler_impl(
        const llama_vocab* vocab,
        const std::vector<std::string>& phrases) {
    const int vocabSize = llama_vocab_n_tokens(vocab);
    std::vector<llama_logit_bias> biases;
    for (const auto& phrase : phrases) add_phrase_biases(vocab, phrase, biases);
    add_nonprintable_biases(vocab, vocabSize, biases);
    return llama_sampler_init_logit_bias(vocabSize, biases.size(), biases.data());
}

/**
 * Adds repetition, frequency, and presence penalties to a sampler chain.
 *
 * @param chain sampler chain to extend
 * @param vocab model vocabulary
 * @param penaltyLastN number of recent tokens considered
 * @param repeatPenalty repetition penalty strength
 * @param freqPenalty frequency penalty strength
 * @param presencePenalty presence penalty strength
 */
void add_penalty_sampler(
        llama_sampler* chain,
        const llama_vocab* vocab,
        int penaltyLastN,
        float repeatPenalty,
        float freqPenalty,
        float presencePenalty) {
    auto* sampler = llama_sampler_init_penalties(
        llama_vocab_n_tokens(vocab), penaltyLastN,
        repeatPenalty, freqPenalty, presencePenalty);
    if (!sampler) throw std::runtime_error("Could not create penalty sampler");
    llama_sampler_chain_add(chain, sampler);
}

/**
 * Adds DRY sampling with the configured repetition settings.
 *
 * @param chain sampler chain to extend
 * @param vocab model vocabulary
 * @param multiplier DRY penalty multiplier
 * @param base DRY penalty base
 * @param allowedLength number of repeated tokens allowed
 * @param penaltyLastN history length used by DRY
 */
void add_dry_sampler(
        llama_sampler* chain,
        const llama_vocab* vocab,
        float multiplier,
        float base,
        int allowedLength,
        int penaltyLastN) {
    auto* sampler = llama_sampler_init_dry(
        vocab, multiplier, base, allowedLength, penaltyLastN, nullptr, 0);
    if (!sampler) throw std::runtime_error("Could not create DRY sampler");
    llama_sampler_chain_add(chain, sampler);
}

/**
 * Adds top-k, min-p, temperature, and random-distribution samplers.
 *
 * @param chain sampler chain to extend
 * @param topK maximum candidates retained by top-k sampling
 * @param minP minimum probability relative to the top candidate
 * @param temperature sampling temperature
 * @param dynamicTemperature dynamic temperature adjustment
 * @param rngSeed seed for the random distribution sampler
 */
void add_sampling_samplers(
        llama_sampler* chain,
        int topK,
        float minP,
        float temperature,
        float dynamicTemperature,
        int rngSeed) {
    auto* topKSampler = llama_sampler_init_top_k(std::max(1, topK));
    if (!topKSampler) throw std::runtime_error("Could not create top-k sampler");
    llama_sampler_chain_add(chain, topKSampler);
    auto* minPSampler = llama_sampler_init_min_p(minP, 1);
    if (!minPSampler) throw std::runtime_error("Could not create min-p sampler");
    llama_sampler_chain_add(chain, minPSampler);
    auto* temperatureSampler = llama_sampler_init_temp_ext(
        temperature, dynamicTemperature, 1.0f);
    if (!temperatureSampler) throw std::runtime_error("Could not create temperature sampler");
    llama_sampler_chain_add(chain, temperatureSampler);
    auto* distributionSampler = llama_sampler_init_dist(rngSeed);
    if (!distributionSampler) throw std::runtime_error("Could not create distribution sampler");
    llama_sampler_chain_add(chain, distributionSampler);
}

} // namespace

/**
 * Creates a logit-bias sampler for banned phrases and nonprintable tokens.
 *
 * @param vocab vocabulary used to tokenize phrases
 * @param phrases phrases to discourage
 * @return initialized sampler owned by the caller
 */
llama_sampler* create_banned_phrase_sampler(
        const llama_vocab* vocab, const std::vector<std::string>& phrases) {
    if (!vocab) throw std::invalid_argument("Vocabulary is required to create a sampler");
    return create_ban_sampler_impl(vocab, phrases);
}

/**
 * Creates a sampler chain from the chat generation settings.
 *
 * @param vocab model vocabulary
 * @param model loaded model
 * @param temperature sampler temperature
 * @param dynamicTemperature dynamic temperature amount
 * @param minP min-p cutoff
 * @param topK top-k cutoff
 * @param penaltyLastN history length for penalties
 * @param repeatPenalty repetition penalty
 * @param freqPenalty frequency penalty
 * @param presencePenalty presence penalty
 * @param dryMultiplier DRY multiplier
 * @param dryBase DRY base
 * @param dryAllowedLength DRY allowed phrase length
 * @param dryPenaltyLastN DRY history length
 * @param rngSeed sampler seed
 * @param bannedPhrases phrases whose tokens receive a negative logit bias
 * @return configured sampler chain
 * @throws std::runtime_error when sampler allocation fails
 */
llama_sampler* create_sampler(
        const llama_vocab* vocab,
        const llama_model* model,
        float temperature,
        float dynamicTemperature,
        float minP,
        int topK,
        int penaltyLastN,
        float repeatPenalty,
        float freqPenalty,
        float presencePenalty,
        float dryMultiplier,
        float dryBase,
        int dryAllowedLength,
        int dryPenaltyLastN,
        int rngSeed,
        const std::vector<std::string>& bannedPhrases) {
    if (!vocab) throw std::invalid_argument("Vocabulary is required to create a sampler");
    (void)model;
    auto* chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!chain) throw std::runtime_error("Could not create sampler chain");
    try {
        auto* banned = create_banned_phrase_sampler(vocab, bannedPhrases);
        if (!banned) throw std::runtime_error("Could not create banned-phrase sampler");
        llama_sampler_chain_add(chain, banned);
        add_penalty_sampler(chain, vocab, penaltyLastN, repeatPenalty, freqPenalty, presencePenalty);
        add_dry_sampler(chain, vocab, dryMultiplier, dryBase, dryAllowedLength, dryPenaltyLastN);
        add_sampling_samplers(chain, topK, minP, temperature, dynamicTemperature, rngSeed);
    } catch (...) {
        llama_sampler_free(chain);
        throw;
    }
    return chain;
}

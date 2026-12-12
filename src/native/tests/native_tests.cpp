/**
 * Model-free and fixture-backed tests for the JNI support library.
 */

#include "llama_jni_internal.hpp"
#include "bert-emotion-classifier.h"
#include "codebook.hpp"
#include "ggml-cpp.h"

#include <array>
#include <cmath>
#include <cstdlib>
#include <functional>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

namespace {

int failures = 0;

/** Records one named test and keeps running after an independent failure. */
void run_test(const std::string& name, const std::function<void()>& test) {
    try {
        test();
        std::cout << "[PASS] " << name << '\n';
    } catch (const std::exception& error) {
        ++failures;
        std::cerr << "[FAIL] " << name << ": " << error.what() << '\n';
    }
}

/** Fails the active test with a readable assertion message. */
void require(bool condition, const std::string& message) {
    if (!condition) throw std::runtime_error(message);
}

/** Checks that a callable throws the requested exception type. */
template <typename Error, typename Operation>
void require_throws(Operation&& operation, const std::string& message) {
    try {
        operation();
    } catch (const Error&) {
        return;
    }
    throw std::runtime_error(message);
}

/** Counts exact substring occurrences in a string. */
size_t count_substring(const std::string& value, const std::string& needle) {
    size_t count = 0;
    size_t offset = 0;
    while ((offset = value.find(needle, offset)) != std::string::npos) {
        ++count;
        offset += needle.size();
    }
    return count;
}

/** Encodes text to vocabulary token IDs for the sampler integration fixture. */
std::vector<llama_token> tokenize(const llama_vocab* vocab, const std::string& text) {
    std::vector<llama_token> tokens(128);
    const int32_t count = llama_tokenize(vocab, text.c_str(),
        static_cast<int32_t>(text.size()), tokens.data(),
        static_cast<int32_t>(tokens.size()), true, true);
    require(count > 0, "fixture text should tokenize");
    tokens.resize(static_cast<size_t>(count));
    return tokens;
}

/** Checks error paths that must reject invalid requests before model access. */
void test_native_argument_validation() {
    require_throws<std::invalid_argument>([] { create_context(nullptr, 8, 8, 8); },
        "context creation should reject a missing model");
    require_throws<std::invalid_argument>([] {
        create_context(reinterpret_cast<llama_model*>(1), 0, 8, 8);
    },
        "context creation should reject invalid sizes");
    require_throws<std::invalid_argument>([] { feed_prompt(nullptr, {1}); },
        "prompt feeding should reject a missing context");
    require_throws<std::invalid_argument>([] { feed_prompt(nullptr, {}); },
        "prompt feeding should reject an empty prompt");
    require_throws<std::invalid_argument>([] {
        run_encoder_inference(nullptr, nullptr, {});
    }, "encoder inference should reject missing inputs");
    require_throws<std::invalid_argument>([] {
        run_generation_loop(nullptr, nullptr, nullptr, {}, 0, 0, 0.0f);
    }, "text generation should reject missing inputs");
    require_throws<std::invalid_argument>([] {
        run_parler_tts_generation(nullptr, nullptr, nullptr, nullptr, {}, {}, 1.0f);
    }, "Parler generation should reject missing request inputs");
}

/** Verifies the encoder JSON shape. */
void test_encoder_json_formatters() {
    const float embeddings[] = {0.25f, -1.5f, 2.0f, 3.125f};
    require(format_embeddings_result_json(embeddings, 2, 2) ==
        "{\"result\":{\"n_tokens\":2,\"n_embd\":2,\"embeddings\":[[0.25,-1.5],[2,3.125]]}}",
        "encoder-only vectors should be nested under result");

}

/** Checks exact-fit and truncated voice descriptions, including required special tokens. */
void test_t5_description_limit() {
    constexpr llama_token bos = 1;
    constexpr llama_token eos = 2;
    const std::vector<llama_token> original = {bos, 10, 11, 12, eos};
    auto tokens = original;
    fit_encoder_input(tokens, original.size(), bos, eos);
    require(tokens == original, "descriptions that fit should keep every token");

    fit_encoder_input(tokens, 4, bos, eos);
    require(tokens == std::vector<llama_token>({bos, 10, 11, eos}),
        "trimming should preserve the prefix and EOS within the limit");
    require_throws<std::invalid_argument>([&] { fit_encoder_input(tokens, 2, bos, eos); },
        "the limit must allow at least one description token alongside BOS and EOS");

    tokens = {10, 11, 12};
    fit_encoder_input(tokens, 2, bos, eos);
    require(tokens == std::vector<llama_token>({10, 11}), "trimming must not add an absent EOS");
}

/** Verifies edge cases and clamping for the PCM-to-base64 conversion. */
void test_pcm_conversion() {
    require(pcm_f32_to_base64_s16le(nullptr, 3).empty(), "null PCM should return empty data");
    const float samples[] = {-1.0f, 1.0f, 0.0f, 0.5f, -0.5f};
    require(pcm_f32_to_base64_s16le(samples, 5) == "AID/fwAA/z8AwA==",
        "PCM should clamp and encode signed 16-bit little-endian samples");
    const float clipped[] = {-2.0f, 2.0f};
    require(pcm_f32_to_base64_s16le(clipped, 2) == "AID/fw==",
        "out-of-range PCM should clamp at the signed 16-bit limits");
    require(pcm_f32_to_base64_s16le(samples, 0).empty(), "zero samples should return empty data");
}

/** Verifies that only sustained quiet samples are removed before assembly. */
void test_parler_silence_trim() {
    constexpr size_t frame = 441;
    std::vector<float> pcm;
    pcm.insert(pcm.end(), 35 * frame, 0.0f);
    pcm.insert(pcm.end(), 3 * frame, 0.25f);
    pcm.insert(pcm.end(), 40 * frame, 0.0f);
    pcm.insert(pcm.end(), 2 * frame, -0.25f);
    pcm.insert(pcm.end(), 35 * frame, 0.0f);
    trim_parler_clip_silence(pcm);
    require(pcm.size() == (8 + 3 + 25 + 2 + 8) * frame, "only quiet runs should shrink");
    require(pcm[8 * frame] == 0.25f && pcm[(8 + 3 + 25) * frame] == -0.25f,
        "speech samples should stay in their original order");
    std::vector<float> short_clip = {0.0f, 0.1f, -0.1f};
    trim_parler_clip_silence(short_clip);
    require(short_clip == std::vector<float>({0.0f, 0.1f, -0.1f}), "short clips should pass through");
}

/** Verifies classifier dimensions, labels, scores, and invalid inputs. */
void test_classifier() {
    const ClassifierHead& head = get_classifier(bert_emotion_classifier);
    std::vector<float> embeddings(static_cast<size_t>(head.input_dim) * 2, 0.0f);
    const std::string result = classify_embedding_matrix(
        embeddings, 2, head.input_dim);
    static const char* labels[] = {
        "admiration", "amusement", "anger", "annoyance", "approval", "caring",
        "confusion", "curiosity", "desire", "disappointment", "disapproval",
        "disgust", "embarrassment", "excitement", "fear", "gratitude", "grief",
        "joy", "love", "nervousness", "optimism", "pride", "realization", "relief",
        "remorse", "sadness", "surprise", "neutral"
    };
    require(result.front() == '{' && result.back() == '}', "classifier output should be a JSON object");
    require(count_substring(result, ":") == 28, "GoEmotions output should contain 28 scores");
    for (const char* label : labels) {
        require(result.find(std::string("\"") + label + "\":") != std::string::npos,
            std::string("classifier output should include label ") + label);
    }
    size_t score_offset = 0;
    while ((score_offset = result.find(':', score_offset)) != std::string::npos) {
        const char* score_start = result.c_str() + score_offset + 1;
        char* score_end = nullptr;
        const double score = std::strtod(score_start, &score_end);
        require(score_end != score_start && std::isfinite(score) && score >= 0.0 && score <= 100.0,
            "classifier scores should be finite percentages");
        score_offset = static_cast<size_t>(score_end - result.c_str());
    }
    require(result == classify_embedding_matrix(embeddings, 2, head.input_dim),
        "classifier results should be deterministic for identical embeddings");
    require_throws<std::invalid_argument>([] {
        classify_embedding_matrix({}, 0, 1024);
    }, "empty classifier input should be rejected");
    require_throws<std::invalid_argument>([] {
        classify_embedding_matrix({0.0f}, 1, 1);
    }, "incorrect classifier dimensions should be rejected");
    require_throws<std::invalid_argument>([&] {
        classify_embedding_matrix(embeddings, 1, head.input_dim);
    }, "nonrectangular classifier input should be rejected");
}

/** Verifies Parler's delayed-codebook alignment and trailing EOS trimming. */
void test_codebook_alignment_and_trimming() {
    constexpr int32_t codebooks = 5;
    std::vector<std::vector<int32_t>> steps(codebooks + 1, std::vector<int32_t>(codebooks));
    for (int32_t step = 0; step < static_cast<int32_t>(steps.size()); ++step) {
        for (int32_t codebook = 0; codebook < codebooks; ++codebook) {
            steps[step][codebook] = step * 100 + codebook;
        }
    }
    require(parler_codebook::align_delayed_steps({}).empty(), "no steps should align to no frames");
    require(parler_codebook::align_delayed_steps(
        std::vector<std::vector<int32_t>>(codebooks - 1, std::vector<int32_t>(codebooks))).empty(),
        "too few delayed steps should align to no frames");
    const auto aligned = parler_codebook::align_delayed_steps(steps);
    require(aligned.size() == 2, "codebook delays plus one extra step should produce two aligned frames");
    for (int32_t codebook = 0; codebook < codebooks; ++codebook) {
        require(aligned[0][codebook] == codebook * 100 + codebook,
            "first aligned frame should account for each codebook delay");
        require(aligned[1][codebook] == (codebook + 1) * 100 + codebook,
            "second aligned frame should account for each codebook delay");
    }

    auto trimmed = aligned;
    trimmed.push_back(aligned.back());
    trimmed[1][3] = 1024;
    parler_codebook::trim_invalid_frames(trimmed, 1024);
    require(trimmed.size() == 1, "invalid audio token should trim that frame and all following frames");
    auto unchanged = aligned;
    parler_codebook::trim_invalid_frames(unchanged, 1024);
    require(unchanged.size() == aligned.size(), "valid frames should remain unchanged");
    unchanged[0][0] = -1;
    parler_codebook::trim_invalid_frames(unchanged, 1024);
    require(unchanged.empty(), "negative audio token should invalidate its frame");
}

/** Verifies frame-major DAC flattening and atomic rejection of invalid codes. */
void test_codebook_flattening() {
    constexpr int32_t codebooks = 6;
    constexpr int32_t audio_vocab = 32;
    std::vector<std::vector<int32_t>> frames(2, std::vector<int32_t>(codebooks));
    for (int32_t frame = 0; frame < 2; ++frame) {
        for (int32_t codebook = 0; codebook < codebooks; ++codebook) {
            frames[frame][codebook] = frame * 10 + codebook;
        }
    }
    std::vector<int32_t> codes{999};
    require(parler_codebook::flatten_valid_frames(frames, codes, audio_vocab), "valid codebooks should flatten");
    require(codes.size() == 2 * codebooks && codes.front() == 0 &&
            codes[codebooks - 1] == codebooks - 1 && codes[codebooks] == 10,
        "flattening should produce frame-major codebook order");
    frames[1][4] = audio_vocab;
    require(!parler_codebook::flatten_valid_frames(frames, codes, audio_vocab),
        "tokens at the exclusive audio vocabulary limit should be rejected");
    require(codes.empty(), "invalid input should not leave a partial DAC code sequence");
    require(!parler_codebook::flatten_valid_frames({}, codes, audio_vocab), "empty frames should not flatten");
    frames[1][4] = -1;
    require(!parler_codebook::flatten_valid_frames(frames, codes, audio_vocab), "negative tokens should be rejected");
}

/** Verifies deterministic top-k, EOS eligibility, and invalid sampler inputs. */
void test_codebook_sampling() {
    const float logits[] = {0.1f, 4.0f, 2.0f, 100.0f};
    uint64_t first_state = 42;
    uint64_t second_state = 42;
    require(parler_codebook::sample_head(logits, 4, 3, 3, false,
        0.0f, 0.0f, 1, first_state) == 1,
        "top-k should exclude EOS when EOS is not allowed");
    require(parler_codebook::sample_head(logits, 4, 3, 3, true,
        0.0f, 0.0f, 1, second_state) == 3,
        "allowed EOS should participate in top-k selection");
    first_state = 123;
    second_state = 123;
    const int32_t sample_a = parler_codebook::sample_head(
        logits, 4, 3, 3, false, 1.0f, 0.0f, 3, first_state);
    const int32_t sample_b = parler_codebook::sample_head(
        logits, 4, 3, 3, false, 1.0f, 0.0f, 3, second_state);
    require(sample_a == sample_b, "identical seeds should sample the same token");
    uint64_t state = 9;
    require(parler_codebook::sample_head(logits, 4, 3, 3, false,
        1.0f, 0.9f, 3, state) == 1,
        "min-p should remove audio candidates too far below the highest probability");
    state = 7;
    require(parler_codebook::sample_head(nullptr, 4, 3, 3, false,
        1.0f, 0.0f, 3, state) < 0, "null logits should be rejected");
    require(parler_codebook::sample_head(logits, 4, 0, 3, false,
        1.0f, 0.0f, 3, state) < 0, "empty audio vocabularies should be rejected");
    require(parler_codebook::sample_head(logits, 4, 5, 3, false,
        1.0f, 0.0f, 3, state) < 0, "audio vocabularies larger than logits should be rejected");
    require(parler_codebook::sample_head(logits, 4, 3, 4, false,
        1.0f, 0.0f, 3, state) < 0, "out-of-range EOS IDs should be rejected");
}

/** Tests BERT text classification over real tokenization metadata. */
void test_vocab_and_banned_phrases(const llama_vocab* vocab) {
    require(vocab != nullptr, "fixture vocabulary should load");
    require(sampler_token_is_printable("Hello, world!\n"), "ordinary text and whitespace should be printable");
    require(!sampler_token_is_printable(std::string("x\x01", 2)), "control bytes should not be printable");
    require(!sampler_token_is_printable(std::string("x\xC0", 2)), "invalid UTF-8 leading bytes should be rejected");

    const auto phrase_tokens = tokenize(vocab, "overused phrase");
    llama_sampler* banned = create_banned_phrase_sampler(vocab, {"overused phrase"});
    require(banned != nullptr, "banned-phrase sampler should initialize");
    std::vector<llama_token_data> candidates;
    for (llama_token token : phrase_tokens) candidates.push_back({token, 0.0f, 0.0f});
    llama_token_data_array distribution{candidates.data(), candidates.size(), -1, false};
    llama_sampler_apply(banned, &distribution);
    for (const auto& candidate : candidates) {
        require(candidate.logit <= -14.9f, "every banned phrase token should receive a negative logit bias");
    }
    llama_sampler_free(banned);

    llama_sampler* full_chain = create_sampler(vocab, nullptr,
        0.8f, 0.0f, 0.02f, 32, 64, 1.0f, 0.0f, 0.0f,
        0.0f, 1.75f, 2, 64, 42, {"overused phrase"});
    require(full_chain != nullptr, "complete chat sampler chain should initialize");
    require(llama_sampler_chain_n(full_chain) == 7,
        "chat sampler should contain ban, penalty, DRY, top-k, min-p, temperature, and distribution stages");
    llama_sampler_free(full_chain);
    require_throws<std::invalid_argument>([] {
        create_banned_phrase_sampler(nullptr, {});
    }, "banned-phrase sampler should reject a missing vocabulary");
    require_throws<std::invalid_argument>([] {
        create_sampler(nullptr, nullptr, 0.8f, 0.0f, 0.02f, 32, 64,
            1.0f, 0.0f, 0.0f, 0.0f, 1.75f, 2, 64, 42, {});
    }, "full sampler should reject a missing vocabulary");
}

/** Tests message fallback joining, including empty and null content. */
void test_message_fallback() {
    const std::vector<llama_chat_message> messages = {
        {"system", "system instructions"}, {"user", "hello"},
        {"assistant", ""}, {"user", "again"}
    };
    require(concatenate_message_content(messages) == "system instructions\nhello\n\nagain",
        "fallback prompt should retain message order and line breaks for empty content");
    require(concatenate_message_content({}).empty(), "empty message list should produce empty text");
}

/** Ensures the standalone DAC entry point rejects invalid pointers and sizes. */
void test_codec_validation() {
    const int32_t codes[] = {0};
    float pcm[4] = {};
    require(parler_tts_decode_dac(nullptr, codes, 1, 1, pcm, 4) == 0,
        "DAC should reject a missing model");
    require(parler_tts_decode_dac(nullptr, nullptr, 1, 1, pcm, 4) == 0,
        "DAC should reject missing code data");
    require(parler_tts_decode_dac(nullptr, codes, 0, 1, pcm, 4) == 0,
        "DAC should reject zero frames");
    require(parler_tts_decode_dac(nullptr, codes, 1, 0, pcm, 4) == 0,
        "DAC should reject zero codebooks");
    require(parler_tts_decode_dac(nullptr, codes, 1, 1, nullptr, 4) == 0,
        "DAC should reject a missing output buffer");
}

/** Compares the GPU graph's matrix and overlap-add math with direct convolution. */
void test_dac_matrix_upsampling() {
    const ggml_context_ptr ctx{ggml_init({1024 * 1024, nullptr, false})};
    const auto cpu = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
    const ggml_backend_ptr backend{cpu ? ggml_backend_dev_init(cpu, nullptr) : nullptr};
    require(ctx && backend, "DAC test needs a CPU backend and a graph context");
    const auto input = ggml_new_tensor_2d(ctx.get(), GGML_TYPE_F32, 3, 2);
    const auto weights = ggml_new_tensor_3d(ctx.get(), GGML_TYPE_F32, 4, 2, 2);
    const float input_samples[] = {1.0f, -0.5f, 0.25f, 0.5f, 0.125f, -1.0f};
    std::copy(std::begin(input_samples), std::end(input_samples), static_cast<float*>(input->data));
    auto* taps = static_cast<float*>(weights->data);
    for (int i = 0; i < 16; ++i) taps[i] = (i - 7) * 0.125f;

    const auto reference = build_parler_dac_upsample(ctx.get(), input, weights, 2, 1, nullptr);
    const auto matrix = build_parler_dac_upsample(ctx.get(), input, weights, 2, 1, backend.get());
    require(matrix->op == GGML_OP_COL2IM_1D, "matrix path should use overlap-add");
    require(ggml_are_same_shape(reference, matrix), "matrix path should preserve DAC frames and channels");
    const auto graph = ggml_new_graph(ctx.get());
    ggml_build_forward_expand(graph, reference);
    ggml_build_forward_expand(graph, matrix);
    require(ggml_backend_graph_compute(backend.get(), graph) == GGML_STATUS_SUCCESS, "DAC graph should execute");
    for (int channel = 0; channel < 2; ++channel) {
        const auto expected = reinterpret_cast<const float*>(static_cast<const char*>(reference->data)
            + channel * reference->nb[1]);
        const auto actual = static_cast<const float*>(matrix->data) + channel * matrix->ne[0];
        for (int sample = 0; sample < 6; ++sample) {
            require(std::abs(expected[sample] - actual[sample]) < 1e-6f,
                "matrix path should reproduce padded transposed convolution");
        }
    }
}

/** Silences fixture-loading logs so test output stays readable. */
void discard_llama_log(enum ggml_log_level, const char*, void*) { }

} // namespace

/** Loads the tiny bundled BERT vocabulary fixture and runs all native tests. */
int main() {
    llama_log_set(discard_llama_log, nullptr);
    llama_backend_init();
#ifdef TEST_METAL_BACKEND
    run_test("Metal backend registration", [] {
        require(ggml_backend_reg_by_name("MTL"), "Metal must be registered in a Metal build");
    });
#endif
    llama_model_params parameters = llama_model_default_params();
    parameters.vocab_only = true;
    llama_model* fixture = llama_model_load_from_file(TEST_VOCAB_GGUF, parameters);
    if (!fixture) {
        std::cerr << "Could not load native test vocabulary: " << TEST_VOCAB_GGUF << '\n';
        llama_backend_free();
        return EXIT_FAILURE;
    }

    const llama_vocab* vocab = llama_model_get_vocab(fixture);
    run_test("native input validation", test_native_argument_validation);
    run_test("encoder JSON formatting", test_encoder_json_formatters);
    run_test("T5 description token limit", test_t5_description_limit);
    run_test("PCM conversion", test_pcm_conversion);
    run_test("Parler silence trimming", test_parler_silence_trim);
    run_test("GoEmotions classifier", test_classifier);
    run_test("codebook alignment and trimming", test_codebook_alignment_and_trimming);
    run_test("codebook flattening", test_codebook_flattening);
    run_test("codebook sampling", test_codebook_sampling);
    run_test("vocabulary and banned phrases", [&] { test_vocab_and_banned_phrases(vocab); });
    run_test("message fallback", test_message_fallback);
    run_test("DAC argument validation", test_codec_validation);
    run_test("DAC matrix upsampling", test_dac_matrix_upsampling);

    llama_model_free(fixture);
    llama_backend_free();
    if (failures) std::cerr << failures << " native test(s) failed\n";
    return failures ? EXIT_FAILURE : EXIT_SUCCESS;
}

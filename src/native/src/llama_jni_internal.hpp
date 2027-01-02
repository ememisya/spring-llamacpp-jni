/**
 * @file llama_jni_internal.hpp
 *
 * Shared declarations for the JNI llama.cpp integration layer.
 */

#ifndef LLAMA_JNI_INTERNAL_HPP
#define LLAMA_JNI_INTERNAL_HPP

#include <jni.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <functional>
#include <iomanip>
#include <limits>
#include <new>
#include <sstream>
#include <stdexcept>
#include <string>
#include <string_view>
#include <utility>
#include <vector>
#include "llama.h"
#include "ggml.h"
#include "ggml-cpu.h"
#include "ggml-backend.h"
#include "ggml-opt.h"


namespace llama_jni {

/** A point-in-time reading for one GPU. A zero total means usage is unavailable. */
struct DeviceBudget {
    size_t available;
    size_t total;

    void check_weights(size_t required) const {
        if (total && required > available) throw std::bad_alloc();
    }

    /** Limit parallel clips, allowing one attempt when the estimate exceeds the budget. */
    int speech_capacity(int64_t reserved, int budget_mib, int requested) const {
        if (!total) return requested;
        constexpr int64_t mib = 1024 * 1024;
        constexpr int64_t graph_workspace = 64 * mib;
        const auto used = static_cast<int64_t>(total - std::min(available, total));
        const auto remaining = std::min<int64_t>(available, budget_mib * mib - used);
        return static_cast<int>(std::clamp<int64_t>(remaining / (reserved + graph_workspace), 1, requested));
    }
};

// Allocation failures logged by llama.cpp belong to the thread performing the operation.
inline thread_local bool* memory_failure = nullptr;

template <typename Operation>
auto with_memory_diagnostics(Operation&& operation) {
    bool allocation_failed = false;
    struct Capture {
        bool* previous = memory_failure;
        explicit Capture(bool& result) { memory_failure = &result; }
        ~Capture() { memory_failure = previous; }
    } capture{allocation_failed};
    try {
        return operation();
    } catch (const std::runtime_error&) {
        if (allocation_failed) throw std::bad_alloc();
        throw;
    }
}

/**
 * Stops native processing when a Java exception is already pending.
 *
 * @param env JNI environment for the current call
 * @param operation description of the JNI operation that failed
 */
inline void check_java_exception(JNIEnv* env, const char* operation) {
    if (env && env->ExceptionCheck()) {
        throw std::runtime_error(operation ? operation : "Java JNI operation failed");
    }
}

/**
 * Raises a Java exception unless JNI already has one pending.
 *
 * @param env JNI environment for the current native call
 * @param class_name fully qualified Java exception class name
 * @param message exception message
 */
inline void throw_java_exception(
        JNIEnv* env, const char* class_name, const char* message) {
    if (!env || env->ExceptionCheck()) return;
    jclass exception_class = env->FindClass(class_name);
    if (!exception_class) return;
    env->ThrowNew(exception_class, message ? message : "Native JNI failure");
    env->DeleteLocalRef(exception_class);
}

/**
 * Runs a JNI operation and converts C++ failures into Java exceptions.
 *
 * @param env JNI environment for the current native call
 * @param fallback safe JNI return value used after an exception
 * @param operation native operation whose result is returned on success
 * @return operation result, or fallback when an exception is pending
 */
template <typename Result, typename Operation>
Result call(JNIEnv* env, Result fallback, Operation&& operation) noexcept {
    if (!env || env->ExceptionCheck()) return fallback;
    try {
        const Result result = std::forward<Operation>(operation)();
        return env->ExceptionCheck() ? fallback : result;
    } catch (const std::invalid_argument& error) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", error.what());
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "com/ememisya/llamacpp/jni/NativeMemoryException", "Native memory allocation failed");
    } catch (const std::exception& error) {
        throw_java_exception(env, "java/lang/IllegalStateException", error.what());
    } catch (...) {
        throw_java_exception(env, "java/lang/IllegalStateException", "Unknown native JNI failure");
    }
    return fallback;
}

/**
 * Runs a void JNI operation and converts C++ failures into Java exceptions.
 *
 * @param env JNI environment for the current native call
 * @param operation native operation to execute
 */
template <typename Operation>
void call_void(JNIEnv* env, Operation&& operation) noexcept {
    if (!env || env->ExceptionCheck()) return;
    try {
        std::forward<Operation>(operation)();
        return;
    } catch (const std::invalid_argument& error) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", error.what());
    } catch (const std::exception& error) {
        throw_java_exception(env, "java/lang/IllegalStateException", error.what());
    } catch (...) {
        throw_java_exception(env, "java/lang/IllegalStateException", "Unknown native JNI failure");
    }
}

} // namespace llama_jni

struct ClassifierHead {
    int num_classes;
    int input_dim;
    int pooler_dim;
    std::vector<float> pooler_weights;
    std::vector<float> pooler_biases;
    std::vector<float> weights;
    std::vector<float> biases;
};

ClassifierHead& get_classifier(const unsigned char* initial_ptr);

std::string classify_embedding_matrix(
    const std::vector<float>& embeddings,
    int32_t n_tokens,
    int32_t n_embd
);

// Stable identifiers shared with the Java speech bridge. Unknown architectures cannot synthesize.
enum class SpeechType { None = 0, Codebooks = 1, Continuous = 2, Residual = 3 };

inline SpeechType speech_type(const llama_model* model) {
    char name[64] = {};
    if (!model || llama_model_meta_val_str(model, "general.architecture", name, sizeof(name)) < 0) {
        return SpeechType::None;
    }
    if (std::strcmp(name, "parler-tts") == 0) return SpeechType::Codebooks;
    if (std::strcmp(name, "pockettts") == 0) return SpeechType::Continuous;
    if (std::strcmp(name, "qwen3tts") == 0) return SpeechType::Residual;
    return SpeechType::None;
}

int get_int_field(JNIEnv* env, jobject obj, const char* getter);
float get_float_field(JNIEnv* env, jobject obj, const char* getter);

llama_context* create_context(
    llama_model* model,
    int contextSize,
    int batchSize,
    int uBatchSize,
    llama_context_type type = LLAMA_CONTEXT_TYPE_DEFAULT
);

llama_sampler* create_sampler(
    const llama_vocab* vocab,
    const struct llama_model* model,
    float temperature,
    float dynamicTemperature,
    float minP,
    int   topK,
    int   penaltyLastN,
    float repeatPenalty,
    float freqPenalty,
    float presencePenalty,
    float dryMultiplier,
    float dryBase,
    int   dryAllowedLength,
    int   dryPenaltyLastN,
    int   rngSeed,
    const std::vector<std::string>& bannedPhrases
);

std::vector<llama_chat_message> extract_messages(
    JNIEnv* env,
    jobject messages
);

void free_messages(std::vector<llama_chat_message>& msgs);

std::string apply_chat_template(
    const struct llama_model* model,
    const std::vector<llama_chat_message>& msgs
);

/** Formats text messages using a model's chat template source. */
std::string apply_chat_template_source(
    const char* tmpl, const std::vector<llama_chat_message>& msgs
);

/**
 * Joins message contents for models without a chat template.
 *
 * @param messages native chat messages
 * @return message contents separated by line breaks
 */
std::string concatenate_message_content(const std::vector<llama_chat_message>& messages);

using InferenceCheckpoint = std::function<void()>;
using TokenPieceCallback = std::function<void(std::string_view)>;

std::string run_generation_loop(
    llama_context* ctx,
    llama_sampler* smpl,
    const llama_vocab* vocab,
    const std::vector<llama_token>& prompt_tokens,
    int32_t max_tokens,
    int32_t soft_limit,
    float soft_limit_penalty,
    const TokenPieceCallback& on_piece = {},
    const InferenceCheckpoint& checkpoint = {}
);

/**
 * Feeds a token prompt in batches that fit the active context.
 *
 * @param ctx active decoder context
 * @param tokens prompt token sequence
 * @return true when every prompt chunk decodes successfully
 */
bool feed_prompt(llama_context* ctx, const std::vector<llama_token>& tokens,
    const InferenceCheckpoint& checkpoint = {});

/**
 * Shortens encoder input to fit its context, preserving its end token when present.
 *
 * @param tokens tokenized encoder input
 * @param limit maximum tokens the encoder can accept
 * @param bos vocabulary start token, or LLAMA_TOKEN_NULL
 * @param eos vocabulary end token, or LLAMA_TOKEN_NULL
 */
void fit_encoder_input(std::vector<llama_token>& tokens, size_t limit, llama_token bos, llama_token eos);

std::string run_encoder_inference(
    llama_context* ctx,
    const llama_model* model,
    const std::vector<llama_token>& prompt_tokens
);

/**
 * Formats encoder vectors as the /encoder result field.
 *
 * @param embeddings row-major encoder vectors
 * @param tokens number of token rows
 * @param width vector width
 * @return JSON object containing result, n_tokens, n_embd, and embeddings
 */
std::string format_embeddings_result_json(const float* embeddings, int32_t tokens, int32_t width);

/**
 * Reports whether vocabulary text is suitable for generated printable output.
 *
 * @param text UTF-8 vocabulary token text
 * @return true for printable text and accepted whitespace
 */
bool sampler_token_is_printable(const std::string& text);

/**
 * Creates the logit-bias sampler for banned phrases and nonprintable tokens.
 *
 * @param vocab model vocabulary used to tokenize and inspect text
 * @param phrases phrases to discourage
 * @return initialized sampler owned by the caller
 */
llama_sampler* create_banned_phrase_sampler(
    const llama_vocab* vocab, const std::vector<std::string>& phrases);

#endif // LLAMA_JNI_INTERNAL_HPP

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

/**
 * Checks whether the loaded model uses the Parler-TTS architecture.
 * @param model model whose GGUF architecture is inspected
 * @return true when the model is Parler-TTS
 */
inline bool is_parler_tts(const struct llama_model* model) {
    char buf[64] = {0};
    if (model && llama_model_meta_val_str(model, "general.architecture", buf, sizeof(buf)) >= 0) {
        return std::strcmp(buf, "parler-tts") == 0;
    }
    return false;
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

std::string pcm_f32_to_base64_s16le(const float* pcm, size_t n_samples);

/** Trims sustained near-silence and shortens quiet sentence boundaries in place. */
void trim_parler_clip_silence(std::vector<float>& pcm);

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

/**
 * Runs Parler codebook generation and encodes the resulting PCM.
 *
 * @param env JNI environment for request settings
 * @param params Java generation settings
 * @param ctx active Parler model context
 * @param model loaded Parler model
 * @param text_tokens tokenized spoken text
 * @param repeat_penalty repetition penalty for audio codebook tokens
 * @return base64 signed 16-bit PCM
 */
std::string run_parler_tts_generation(
    JNIEnv* env,
    jobject chatParamsObj,
    llama_context* ctx,
    const struct llama_model* model,
    const std::vector<llama_token>& text_tokens,
    const InferenceCheckpoint& checkpoint,
    float repeat_penalty
);

/** Builds one DAC upsampling layer. A null backend selects direct convolution. */
ggml_tensor* build_parler_dac_upsample(
    ggml_context* ctx,
    ggml_tensor* input,
    ggml_tensor* weight,
    int32_t stride,
    int32_t padding,
    ggml_backend_t matrix_backend
);

#endif // LLAMA_JNI_INTERNAL_HPP

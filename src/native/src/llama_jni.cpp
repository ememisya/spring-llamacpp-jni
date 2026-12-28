/**
 * @file llama_jni.cpp
 * JNI entry points and request preparation for the llama.cpp integration.
 */

#include "llama_jni_internal.hpp"
#include "llama-ext.h"
#include "util/graph.hpp"
#include "tts/audio/pcm.hpp"
#include "tts/generation/codebook.hpp"
#include "tts/generation/continuous.hpp"
#include "tts/generation/residual.hpp"
#include "image/flux.hpp"
#include "models/models.h"

#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <cstdio>
#include <utility>
#include <vector>

/**
 * Stages external T5 vectors on the thread generating a Parler clip.
 *
 * @param embeddings row-major T5 token embeddings
 * @param n_enc number of encoded T5 tokens
 * @param n_embd embedding width for each token
 */
extern "C" void llama_set_thread_cross_embeddings(
        const float* embeddings,
        int32_t n_enc,
        int32_t n_embd) noexcept;

namespace {

enum class LogThreshold { Off, Debug, Info, Warn, Error };

std::atomic<LogThreshold> g_log_threshold{LogThreshold::Warn};

template <typename Result, typename Operation>
Result call_with_memory_diagnostics(JNIEnv* env, Result fallback, Operation&& operation) {
    return llama_jni::call(env, fallback, [&] {
        return llama_jni::with_memory_diagnostics(std::forward<Operation>(operation));
    });
}

/**
 * Converts the application.yml log level into the JNI logging threshold.
 * @param value configured log level name
 * @return matching threshold, or WARN when the value is missing or invalid
 */
LogThreshold parse_log_threshold(const char* value) {
    if (!value) return LogThreshold::Warn;
    if (std::strcmp(value, "OFF") == 0) return LogThreshold::Off;
    if (std::strcmp(value, "DEBUG") == 0) return LogThreshold::Debug;
    if (std::strcmp(value, "INFO") == 0) return LogThreshold::Info;
    if (std::strcmp(value, "WARN") == 0) return LogThreshold::Warn;
    if (std::strcmp(value, "ERROR") == 0) return LogThreshold::Error;
    return LogThreshold::Warn;
}

/**
 * Checks whether a ggml message passes the configured log threshold.
 * @param level message severity
 * @param threshold configured minimum severity
 * @return true when the message should be written
 */
bool should_log(enum ggml_log_level level, LogThreshold threshold) {
    if (threshold == LogThreshold::Off) return false;
    int minimum = GGML_LOG_LEVEL_WARN;
    switch (threshold) {
        case LogThreshold::Debug: minimum = GGML_LOG_LEVEL_DEBUG; break;
        case LogThreshold::Info: minimum = GGML_LOG_LEVEL_INFO; break;
        case LogThreshold::Warn: minimum = GGML_LOG_LEVEL_WARN; break;
        case LogThreshold::Error: minimum = GGML_LOG_LEVEL_ERROR; break;
        case LogThreshold::Off: return false;
    }
    return static_cast<int>(level) >= minimum;
}

/**
 * Sends ggml messages to stderr when they meet the application threshold.
 * @param level message severity
 * @param message formatted ggml message
 * @param user_data unused ggml callback data
 */
void filtered_log_callback(enum ggml_log_level level, const char* message, void* user_data) {
    (void)user_data;
    if (!message) return;
    if (llama_jni::memory_failure && level == GGML_LOG_LEVEL_ERROR) {
        *llama_jni::memory_failure |= std::strstr(message, "out of memory") ||
            std::strstr(message, "Out of memory") ||
            std::strstr(message, "Cannot allocate memory") ||
            std::strstr(message, "std::bad_alloc") ||
            std::strstr(message, "unable to allocate ") ||
            std::strstr(message, "failed to allocate ") ||
            std::strstr(message, "failed to reserve initial output buffer");
    }
    const auto threshold = g_log_threshold.load(std::memory_order_relaxed);
    if (should_log(level, threshold)) std::fprintf(stderr, "%s", message);
}

/**
 * Installs the stderr callback using the configured ggml log threshold.
 * @param env JNI environment used to read the Java string
 * @param logLevel level supplied by the Java configuration bean
 */
void configure_ggml_logging(JNIEnv* env, jstring logLevel) {
    const char* value = env && logLevel ? env->GetStringUTFChars(logLevel, nullptr) : nullptr;
    g_log_threshold.store(parse_log_threshold(value), std::memory_order_relaxed);
    if (value) env->ReleaseStringUTFChars(logLevel, value);
    llama_log_set(filtered_log_callback, nullptr);
}

/**
 * Copies and validates one row of a Java embedding matrix.
 * @param env JNI environment
 * @param array Java matrix
 * @param index row index to copy
 * @param rowCount total matrix row count
 * @param width shared row width, initialized from row zero
 * @param output flattened destination buffer
 * @return true when the row was copied without a JNI exception
 */
bool copy_embedding_row(
        JNIEnv* env,
        jobjectArray array,
        jsize index,
        jsize rowCount,
        int32_t& width,
        std::vector<float>& output) {
    auto row = static_cast<jfloatArray>(env->GetObjectArrayElement(array, index));
    if (!row || env->ExceptionCheck()) return false;
    const jsize rowWidth = env->GetArrayLength(row);
    if (rowWidth <= 0 || (index > 0 && rowWidth != width)) {
        env->DeleteLocalRef(row);
        return false;
    }
    if (index == 0) {
        width = static_cast<int32_t>(rowWidth);
        output.resize(static_cast<size_t>(rowCount) * width);
    }
    const jsize offset = static_cast<jsize>(index * width);
    env->GetFloatArrayRegion(row, 0, rowWidth, output.data() + offset);
    env->DeleteLocalRef(row);
    return !env->ExceptionCheck();
}

/**
 * Flattens a Java float matrix and returns its dimensions.
 * @param env JNI environment
 * @param array Java float matrix
 * @param output flattened destination buffer
 * @param rows output row count
 * @param cols output feature width
 * @return true when a nonempty rectangular matrix was copied
 */
bool flatten_embedding_array(
        JNIEnv* env,
        jobjectArray array,
        std::vector<float>& output,
        int32_t& rows,
        int32_t& cols) {
    if (!env || !array || env->ExceptionCheck()) return false;
    const jsize count = env->GetArrayLength(array);
    if (env->ExceptionCheck() || count <= 0) return false;
    for (jsize row = 0; row < count; ++row) {
        if (!copy_embedding_row(env, array, row, count, cols, output)) return false;
    }
    rows = static_cast<int32_t>(count);
    return !output.empty();
}

struct Flattened2DEmbeddings {
    std::vector<float> flat;
    int32_t rows = 0;
    int32_t cols = 0;
    bool valid = false;

    /**
     * Flattens Java embeddings for the native TTS generator.
     * @param env JNI environment
     * @param values Java float matrix
     */
    Flattened2DEmbeddings(JNIEnv* env, jobjectArray values)
        : valid(flatten_embedding_array(env, values, flat, rows, cols)) {
        llama_jni::check_java_exception(env, "Could not read Java embedding matrix");
        if (values && !valid) {
            throw std::invalid_argument("Embedding matrix must be nonempty and rectangular");
        }
    }
};

void use_compatible_embeddings(const llama_model* model, Flattened2DEmbeddings& embeddings) {
    if (!embeddings.valid || speech_type(model) != SpeechType::Codebooks) return;

    const auto* parler = static_cast<const llama_model_parler_tts*>(model);
    const auto expected_width = parler->wk_cross.front()->ne[0];
    if (embeddings.cols == expected_width) return;

    const auto warning = "Parler TTS: received " + std::to_string(embeddings.cols) +
        "-wide T5 embeddings, expected " + std::to_string(expected_width) +
        ". Using the GGUF's built-in conditioning.\n";
    filtered_log_callback(GGML_LOG_LEVEL_WARN, warning.c_str(), nullptr);
    embeddings.valid = false;
}

struct CrossEmbeddingsGuard {
    explicit CrossEmbeddingsGuard(const Flattened2DEmbeddings& embeddings) {
        if (embeddings.valid) {
            llama_set_thread_cross_embeddings(embeddings.flat.data(), embeddings.rows, embeddings.cols);
        }
    }

    ~CrossEmbeddingsGuard() {
        llama_set_thread_cross_embeddings(nullptr, 0, 0);
    }
};

/** Reports a context change through the optional Java memory observer. */
void notify_memory_changed(JNIEnv* env) {
    if (env->ExceptionCheck()) return;
    const auto bridge = env->FindClass("com/ememisya/llamacpp/jni/LlamaCpp");
    if (bridge) {
        const auto notify = env->GetStaticMethodID(bridge, "memoryChanged", "()V");
        if (notify) env->CallStaticVoidMethod(bridge, notify);
        env->DeleteLocalRef(bridge);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
}

struct ContextGuard {
    JNIEnv* env;
    llama_context* value;

    ContextGuard(JNIEnv* env, llama_context* context) : env(env), value(context) {
        if (value) notify_memory_changed(env);
    }

    /**
     * Frees the inference context owned by this guard.
     */
    ~ContextGuard() {
        if (value) {
            llama_free(value);
            notify_memory_changed(env);
        }
    }
};

struct SamplerGuard {
    llama_sampler* value;
    /** Frees the sampler chain when generation exits or throws. */
    ~SamplerGuard() { if (value) llama_sampler_free(value); }
};

struct MessageListGuard {
    std::vector<llama_chat_message> value;

    /**
     * Frees the native message strings held by this guard.
     */
    ~MessageListGuard() { free_messages(value); }
};

struct SamplingSettings {
    float temperature;
    float dynamicTemperature;
    float minP;
    int topK;
    int penaltyLastN;
    float repeatPenalty;
    float freqPenalty;
    float presencePenalty;
    float dryMultiplier;
    float dryBase;
    int dryAllowedLength;
    int dryPenaltyLastN;
    int rngSeed;
    std::vector<std::string> bannedPhrases;
};

struct StringListAccessors {
    jmethodID size = nullptr;
    jmethodID get = nullptr;
};

/**
 * Calls a zero-argument object getter and releases its class reference.
 * @param env JNI environment
 * @param object Java object holding the getter
 * @param getter getter method name
 * @param signature JNI method signature
 * @return getter result or null
 */
jobject call_object_getter(JNIEnv* env, jobject object, const char* getter, const char* signature) {
    if (!env || !object || !getter || !signature) {
        throw std::invalid_argument("Java request getter is unavailable");
    }
    jclass objectClass = env->GetObjectClass(object);
    if (!objectClass) {
        llama_jni::check_java_exception(env, "Could not inspect Java request object");
        throw std::runtime_error("Could not inspect Java request object");
    }
    jmethodID method = env->GetMethodID(objectClass, getter, signature);
    if (!method) {
        env->DeleteLocalRef(objectClass);
        llama_jni::check_java_exception(env, "Could not resolve Java request getter");
        throw std::runtime_error(std::string("Missing Java request getter: ") + getter);
    }
    jobject result = env->CallObjectMethod(object, method);
    env->DeleteLocalRef(objectClass);
    llama_jni::check_java_exception(env, "Java request getter failed");
    return result;
}

/**
 * Loads list size and item accessors from a Java list instance.
 * @param env JNI environment
 * @param list Java list object
 * @param accessors destination accessor IDs
 * @return true when both methods were found
 */
bool load_string_list_accessors(JNIEnv* env, jobject list, StringListAccessors& accessors) {
    jclass listClass = env->GetObjectClass(list);
    if (!listClass) {
        llama_jni::check_java_exception(env, "Could not inspect Java string list");
        throw std::runtime_error("Could not inspect Java string list");
    }
    accessors.size = env->GetMethodID(listClass, "size", "()I");
    accessors.get = env->GetMethodID(listClass, "get", "(I)Ljava/lang/Object;");
    env->DeleteLocalRef(listClass);
    llama_jni::check_java_exception(env, "Could not resolve Java string list accessors");
    if (!accessors.size || !accessors.get) {
        throw std::runtime_error("Could not resolve Java string list accessors");
    }
    return accessors.size && accessors.get;
}

/**
 * Copies one Java string value into UTF-8 storage.
 * @param env JNI environment
 * @param value Java string
 * @return copied Java string
 */
std::string copy_java_string(JNIEnv* env, jstring value) {
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) {
        llama_jni::check_java_exception(env, "Could not read Java string value");
        throw std::runtime_error("Could not read Java string value");
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

/**
 * Copies one indexed non-empty string into the native list.
 * @param env JNI environment
 * @param list Java list object
 * @param accessors loaded list accessor IDs
 * @param index list index to copy
 * @param values native destination list
 * @return true when the JNI call completed successfully
 */
bool append_java_string(JNIEnv* env, jobject list, const StringListAccessors& accessors,
        jint index, std::vector<std::string>& values) {
    jstring phrase = static_cast<jstring>(env->CallObjectMethod(list, accessors.get, index));
    if (env->ExceptionCheck()) return false;
    if (!phrase) return true;
    std::string value = copy_java_string(env, phrase);
    if (!value.empty()) values.push_back(std::move(value));
    env->DeleteLocalRef(phrase);
    return !env->ExceptionCheck();
}

/**
 * Reads a Java string list from a ChatParams getter.
 * @param env JNI environment
 * @param params Java request object
 * @param getter getter method name
 * @return copied non-empty list values
 */
std::vector<std::string> read_string_list_field(JNIEnv* env, jobject params, const char* getter) {
    std::vector<std::string> values;
    jobject list = call_object_getter(env, params, getter, "()Ljava/util/List;");
    StringListAccessors accessors;
    if (!list) return values;
    if (!load_string_list_accessors(env, list, accessors)) {
        env->DeleteLocalRef(list);
        return values;
    }
    const jint count = env->CallIntMethod(list, accessors.size);
    llama_jni::check_java_exception(env, "Could not read Java string list size");
    for (jint i = 0; i < count && !env->ExceptionCheck(); ++i) {
        if (!append_java_string(env, list, accessors, i, values)) break;
    }
    env->DeleteLocalRef(list);
    llama_jni::check_java_exception(env, "Could not read Java string list values");
    return values;
}

/**
 * Reads sampler settings from the Java ChatParams instance.
 * @param env JNI environment
 * @param params Java generation request
 * @return sampler configuration copied from the request
 */
SamplingSettings read_sampling_settings(JNIEnv* env, jobject params) {
    return {
        get_float_field(env, params, "getTemperature"),
        get_float_field(env, params, "getDynamicTemperature"),
        get_float_field(env, params, "getMinP"),
        std::max(1, get_int_field(env, params, "getTopK")),
        get_int_field(env, params, "getPenaltyLastN"),
        get_float_field(env, params, "getRepeatPenalty"),
        get_float_field(env, params, "getFreqPenalty"),
        get_float_field(env, params, "getPresencePenalty"),
        get_float_field(env, params, "getDryMultiplier"),
        get_float_field(env, params, "getDryBase"),
        get_int_field(env, params, "getDryAllowedLength"),
        get_int_field(env, params, "getDryPenaltyLastN"),
        get_int_field(env, params, "getRngSeed"),
        read_string_list_field(env, params, "getBannedPhrases")
    };
}

/**
 * Creates a sampler from Java request settings.
 * @param env JNI environment
 * @param params Java generation request
 * @param vocab model vocabulary
 * @param model loaded model
 * @return sampler chain, or null when creation fails
 */
llama_sampler* extract_and_create_sampler(
        JNIEnv* env,
        jobject params,
        const llama_vocab* vocab,
        const llama_model* model) {
    const auto s = read_sampling_settings(env, params);
    return create_sampler(vocab, model, s.temperature, s.dynamicTemperature, s.minP,
        s.topK, s.penaltyLastN, s.repeatPenalty, s.freqPenalty, s.presencePenalty,
        s.dryMultiplier, s.dryBase, s.dryAllowedLength, s.dryPenaltyLastN,
        s.rngSeed, s.bannedPhrases);
}

/**
 * Tokenizes a full prompt with the vocabulary's special tokens when requested.
 * @param vocab model vocabulary
 * @param text text to tokenize
 * @param specialTokens whether to add and parse special tokens
 * @return token IDs, or an empty vector when tokenization fails
 */
std::vector<llama_token> tokenize_prompt(
        const llama_vocab* vocab, const std::string& text, bool specialTokens) {
    if (!vocab || text.empty()) return {};
    const int32_t capacity = -llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, specialTokens, specialTokens);
    if (capacity <= 0) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(capacity));
    const int32_t count = llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()),
        tokens.data(), capacity, specialTokens, specialTokens);
    if (count < 0) return {};
    tokens.resize(static_cast<size_t>(count));
    return tokens;
}

std::vector<llama_token> tokenize_prepared_prompt(
        const llama_vocab* vocab, const std::string& prompt, bool codebookModel) {
    if (prompt.empty()) throw std::invalid_argument("Prompt is empty");
    auto tokens = tokenize_prompt(vocab, prompt, !codebookModel);
    if (tokens.empty()) throw std::invalid_argument("Prompt tokenization failed");
    if (codebookModel && llama_vocab_eos(vocab) >= 0) tokens.push_back(llama_vocab_eos(vocab));
    return tokens;
}

/**
 * Formats and tokenizes a full prompt without allocating an inference context.
 * @param env JNI environment
 * @param javaMessages Java prompt messages
 * @param model loaded model
 * @param vocab model vocabulary
 * @param applyTemplate whether to apply the model's chat template
 * @param codebookModel whether to tokenize spoken text and append EOS
 * @return the input tokens
 */
std::vector<llama_token> prepare_prompt_tokens(
        JNIEnv* env,
        jobject javaMessages,
        const llama_model* model,
        const llama_vocab* vocab,
        bool applyTemplate,
        bool codebookModel) {
    MessageListGuard messages{extract_messages(env, javaMessages)};
    const std::string prompt = applyTemplate ? apply_chat_template(model, messages.value)
        : concatenate_message_content(messages.value);
    return tokenize_prepared_prompt(vocab, prompt, codebookModel);
}

/**
 * Creates a Java string unless JNI already has a pending exception.
 * @param env JNI environment
 * @param value UTF-8 string to copy
 * @return Java string, or null when JNI cannot create one
 */
jstring to_jstring_safe(JNIEnv* env, const std::string& value) {
    if (!env || env->ExceptionCheck()) return nullptr;
    jstring result = env->NewStringUTF(value.c_str());
    if (!result) {
        llama_jni::check_java_exception(env, "Could not allocate Java response string");
        throw std::runtime_error("Could not allocate Java response string");
    }
    return result;
}

/** Copies UTF-8 bytes without asking JNI to interpret them as modified UTF-8. */
jbyteArray to_java_bytes(JNIEnv* env, std::string_view value) {
    if (value.size() > static_cast<size_t>(std::numeric_limits<jsize>::max())) {
        throw std::runtime_error("Generated response exceeds Java array capacity");
    }
    const auto size = static_cast<jsize>(value.size());
    const auto bytes = env->NewByteArray(size);
    llama_jni::check_java_exception(env, "Could not allocate generated text bytes");
    if (!bytes) throw std::runtime_error("Could not allocate generated text bytes");
    if (size > 0) {
        env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte*>(value.data()));
        llama_jni::check_java_exception(env, "Could not copy generated text bytes");
    }
    return bytes;
}

/** Polls the Java worker's interrupt flag on the JNI calling thread. */
InferenceCheckpoint inference_checkpoint(JNIEnv* env) {
    const auto type = env->FindClass("java/lang/Thread");
    llama_jni::check_java_exception(env, "Could not resolve the inference thread");
    const auto current = env->GetStaticMethodID(type, "currentThread", "()Ljava/lang/Thread;");
    llama_jni::check_java_exception(env, "Could not resolve the current inference thread");
    const auto interrupted = env->GetMethodID(type, "isInterrupted", "()Z");
    llama_jni::check_java_exception(env, "Could not resolve inference cancellation");
    const auto thread = env->CallStaticObjectMethod(type, current);
    llama_jni::check_java_exception(env, "Could not read the current inference thread");
    return [env, thread, interrupted] {
        const bool canceled = env->CallBooleanMethod(thread, interrupted);
        llama_jni::check_java_exception(env, "Could not check inference cancellation");
        if (canceled) throw std::runtime_error("Chat generation was canceled");
    };
}

/** Calls the Java consumer on the native generation thread for each token piece. */
TokenPieceCallback token_piece_callback(JNIEnv* env, jobject consumer) {
    if (!consumer) return {};
    const auto type = env->GetObjectClass(consumer);
    llama_jni::check_java_exception(env, "Could not resolve the preview consumer");
    if (!type) throw std::runtime_error("Could not resolve the preview consumer");
    const auto accept = env->GetMethodID(type, "accept", "(Ljava/lang/Object;)V");
    env->DeleteLocalRef(type);
    llama_jni::check_java_exception(env, "Could not resolve the preview consumer");
    if (!accept) throw std::runtime_error("Could not resolve the preview consumer");
    return [env, consumer, accept](std::string_view piece) {
        const auto bytes = to_java_bytes(env, piece);
        env->CallVoidMethod(consumer, accept, bytes);
        env->DeleteLocalRef(bytes);
        llama_jni::check_java_exception(env, "Could not publish generated text");
    };
}

/**
 * Generates ordinary text with a temporary sampler.
 * @param env JNI environment
 * @param params Java request and sampling settings
 * @param ctx active decoder context
 * @param vocab model vocabulary
 * @param model loaded model
 * @param tokens prepared prompt token IDs
 * @param on_piece optional receiver for generated bytes
 * @return generated text
 */
std::string run_chat_completion(
        JNIEnv* env,
        jobject params,
        llama_context* ctx,
        const llama_vocab* vocab,
        const llama_model* model,
        const std::vector<llama_token>& tokens,
        const TokenPieceCallback& on_piece, const InferenceCheckpoint& checkpoint) {
    SamplerGuard sampler{extract_and_create_sampler(env, params, vocab, model)};
    if (!sampler.value) throw std::runtime_error("Could not create generation sampler");
    return run_generation_loop(ctx, sampler.value, vocab, tokens,
        get_int_field(env, params, "getMaxTokens"),
        get_int_field(env, params, "getSoftLimit"),
        get_float_field(env, params, "getSoftLimitPenalty"), on_piece, checkpoint);
}

int64_t audio_steps(JNIEnv* env, jobject params, const llama_model_parler_tts& model) {
    const int maxTokens = get_int_field(env, params, "getMaxTokens");
    return maxTokens > 0 ? std::min<int64_t>(model.max_generation, maxTokens) : model.max_generation;
}

int codebook_context_size(JNIEnv* env, jobject params, const llama_model_parler_tts& model, int64_t promptSize) {
    const int requested = get_int_field(env, params, "getContextSize");
    const int trained = llama_model_n_ctx_train(&model);
    const int context = trained > 0 ? std::min(requested, trained) : requested;
    return static_cast<int>(std::min<int64_t>(context, promptSize + audio_steps(env, params, model)));
}

llama_context* create_codebook_context(JNIEnv* env, jobject params, llama_model* model, size_t promptSize) {
    const int contextSize = codebook_context_size(env, params, *static_cast<const llama_model_parler_tts*>(model), promptSize);
    // Prompt ingestion is the only step that needs more than one input token at a time.
    const int batchSize = std::min(get_int_field(env, params, "getBatchSize"), static_cast<int>(promptSize));
    const int microBatchSize = std::min(get_int_field(env, params, "getuBatchSize"), static_cast<int>(promptSize));
    return create_context(model, contextSize, batchSize, microBatchSize);
}

using DeviceMemory = std::map<ggml_backend_dev_t, int64_t>;
constexpr int64_t mebibyte = 1024 * 1024;

bool is_gpu(ggml_backend_dev_t device) {
    return device && (ggml_backend_dev_type(device) == GGML_BACKEND_DEVICE_TYPE_GPU
            || ggml_backend_dev_type(device) == GGML_BACKEND_DEVICE_TYPE_IGPU);
}

llama_context * create_speech_context(JNIEnv * env, jobject params, llama_model * model) {
    const int size = std::min(get_int_field(env, params, "getContextSize"), llama_model_n_ctx_train(model));
    auto context = create_context(model, size, get_int_field(env, params, "getBatchSize"),
            get_int_field(env, params, "getuBatchSize"));
    if (!context) throw std::runtime_error("Could not create speech context");
    return context;
}

// A single context probe measures the actual layer split, KV cache and scheduler
// reservations. Free it before querying available memory or admitting a clip.
DeviceMemory projected_memory(JNIEnv * env, jobject params, llama_model * model) {
    auto device = llama_jni::preferred_device();
    if (!device) return {};
    std::unique_ptr<llama_context, decltype(&llama_free)> probe(create_speech_context(env, params, model), llama_free);
    DeviceMemory perContext;
    for (const auto & [buffer, usage] : llama_get_memory_breakdown(probe.get())) {
        auto owner = ggml_backend_buft_get_device(buffer);
        if (is_gpu(owner)) perContext[owner] += usage.context + usage.compute;
    }
    // Projector weights are already resident. Only graph scratch space is per clip.
    const auto scratch = speech_type(model) == SpeechType::Residual ? 256 : 128;
    perContext[device] += scratch * mebibyte;
    return perContext;
}

DeviceMemory codebook_memory(JNIEnv* env, jobject params, const llama_model_parler_tts& model,
        int playSteps, int stride) {
    constexpr int64_t cellAlignment = 256;
    constexpr int64_t maxPromptSize = 256;
    const int64_t context = std::max<int64_t>(1, codebook_context_size(env, params, model, maxPromptSize));
    const int64_t cells = (context + cellAlignment - 1) / cellAlignment * cellAlignment;
    DeviceMemory perContext;
    for (uint32_t layer = 0; layer < model.hparams.n_layer(); ++layer) {
        auto* device = model.dev_layer(layer);
        if (is_gpu(device)) {
            perContext[device] += cells * (model.hparams.n_embd_k_gqa(layer) + model.hparams.n_embd_v_gqa(layer))
                * sizeof(ggml_fp16_t);
        }
    }
    auto* output = model.dev_output();
    if (is_gpu(output)) {
        const int64_t steps = std::min(context, audio_steps(env, params, model));
        const int64_t overlap = stride < 0 ? playSteps / 6 : stride / model.dac_hop_length + 1;
        // Include convolution context and a partial final window in the codec estimate.
        const int64_t window = playSteps > 0 ? std::min(steps, playSteps + overlap + 32) : steps;
        int64_t strideProduct = 1;
        int64_t activationValues = 0;
        for (const auto& block : model.dac_blocks) {
            strideProduct *= block.stride;
            activationValues += strideProduct * block.bias->ne[0];
        }
        // Budget for codec activations and their working buffers in addition to the decoder KV cache.
        perContext[output] += window * activationValues * sizeof(float) * 6;
    }
    return perContext;
}

llama_jni::DeviceBudget device_budget(ggml_backend_dev_t device) {
    llama_jni::DeviceBudget budget{};
    ggml_backend_dev_memory(device, &budget.available, &budget.total);
    return budget;
}

int speech_capacity(const DeviceMemory & perContext, int budgetMiB, int requested) {
    if (perContext.empty()) return 1;
    int capacity = requested;
    for (const auto& [device, reserved] : perContext) {
        capacity = device_budget(device).speech_capacity(reserved, budgetMiB, capacity);
    }
    return capacity;
}

/** Chat uses the text sampler. Speech decoding is selected separately by model type. */
std::string generate_with_new_context(JNIEnv* env, jobject params, jobject messages, llama_model* model,
        jobjectArray embeddings, const TokenPieceCallback& on_piece, const InferenceCheckpoint& checkpoint) {
    checkpoint();
    if (speech_type(model) != SpeechType::None || embeddings) {
        throw std::invalid_argument("Use the speech endpoint for speech models and voice conditioning");
    }
    if (llama_model_has_encoder(model)) {
        throw std::invalid_argument("Use the encoder endpoint for models with an encoder");
    }
    const auto vocab = llama_model_get_vocab(model);
    const auto tokens = prepare_prompt_tokens(env, messages, model, vocab, true, false);
    ContextGuard context{env, create_context(model, get_int_field(env, params, "getContextSize"),
        get_int_field(env, params, "getBatchSize"), get_int_field(env, params, "getuBatchSize"))};
    if (!context.value) throw std::runtime_error("Could not create inference context");
    return run_chat_completion(env, params, context.value, vocab, model, tokens, on_piece, checkpoint);
}

/** Paths and prompts cross JNI in standard UTF-8, including supplementary characters. */
std::string read_utf8(JNIEnv * env, jbyteArray input) {
    if (!input) throw std::invalid_argument("Missing UTF-8 input");
    const auto length = env->GetArrayLength(input);
    if (!length) throw std::invalid_argument("Empty UTF-8 input");
    std::string value(length, '\0');
    env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte *>(value.data()));
    llama_jni::check_java_exception(env, "Could not read UTF-8 input");
    if (value.find('\0') != std::string::npos) throw std::invalid_argument("Unexpected NUL in UTF-8 input");
    return value;
}

// Ask llama.cpp for the size of this exact layer split without materializing weights.
// This is an early rejection only. Other workers may allocate between the probe and load.
static void check_weight_capacity(const std::string & path, llama_model_params params) {
    if (params.vocab_only || params.n_gpu_layers == 0 || !llama_jni::preferred_device()) return;
    params.no_alloc = true;
    params.load_mode = LLAMA_LOAD_MODE_NONE;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> probe(
            llama_model_load_from_file(path.c_str(), params), llama_model_free);
    if (!probe) throw std::runtime_error("Could not load model: " + path);
    DeviceMemory required;
    for (const auto & [buffer, bytes] : probe->memory_breakdown()) {
        const auto device = ggml_backend_buft_get_device(buffer);
        if (is_gpu(device) && !ggml_backend_buft_is_host(buffer)) required[device] += bytes;
    }
    for (const auto & [device, bytes] : required) {
        device_budget(device).check_weights(bytes);
    }
}

/**
 * Loads a GGUF model from a UTF-8 filesystem path.
 * @param env JNI environment
 * @param modelPath UTF-8 path bytes
 * @param gpuLayers number of layers to offload
 * @param vocabOnly whether to skip loading weights
 * @param fit_gpu automatically size offload for the prompt upsampler
 * @return loaded model pointer
 */
llama_model* load_model(JNIEnv* env, jbyteArray modelPath, jint gpuLayers, bool vocabOnly, bool fit_gpu) {
    if (!env || !modelPath) throw std::invalid_argument("Model path is required");
    if (gpuLayers < -1) throw std::invalid_argument("GPU layers must be -1 or non-negative");
    if (env->GetArrayLength(modelPath) == 0) throw std::invalid_argument("Model path is empty");
    const auto path = read_utf8(env, modelPath);
    auto params = llama_model_default_params();
    static ggml_backend_dev_t cpuOnlyDevices[] = {nullptr};
    if (gpuLayers == 0) params.devices = cpuOnlyDevices;
    params.n_gpu_layers = gpuLayers;
    if (fit_gpu && gpuLayers < 0) {
        auto device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU);
        if (!device) device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU);
        params.n_gpu_layers = device ? flux::auto_layers(path, device) : 0;
    }
    params.vocab_only = vocabOnly;
    params.no_host = true;
    return llama_jni::with_memory_diagnostics([&] {
        check_weight_capacity(path, params);
        auto* model = llama_model_load_from_file(path.c_str(), params);
        if (!model) throw std::runtime_error("Could not load model: " + path);
        if (model->arch == LLM_ARCH_FLUX) {
            llama_model_free(model);
            throw std::invalid_argument("Use Image mode for FLUX. It cannot tokenize chat messages.");
        }
        return model;
    });
}

void raise_encoder_context_limit(JNIEnv* env, jint promptTokens, jint contextSize, jint trainedContextSize) {
    const auto type = env->FindClass("com/ememisya/llamacpp/jni/EncoderContextLimitException");
    if (!type) return;
    const auto constructor = env->GetMethodID(type, "<init>", "(III)V");
    if (!constructor) return;
    const auto error = env->NewObject(type, constructor, promptTokens, contextSize, trainedContextSize);
    if (error) env->Throw(static_cast<jthrowable>(error));
}

jstring encode_chat(JNIEnv* env, jlong modelPtr, jobject params, jobject javaMessages,
        jboolean truncateInput) {
    return call_with_memory_diagnostics<jstring>(env, nullptr, [&] {
        auto* model = reinterpret_cast<llama_model*>(modelPtr);
        if (!model || !params) throw std::invalid_argument("Model and request are required");
        if (!llama_model_has_encoder(model)) {
            throw std::invalid_argument("Model does not support encoder inference");
        }

        const auto checkpoint = inference_checkpoint(env);
        checkpoint();
        const bool speechDescription = model->arch == LLM_ARCH_T5 || model->arch == LLM_ARCH_T5ENCODER;
        const bool bert = model->arch == LLM_ARCH_BERT;
        const auto vocab = llama_model_get_vocab(model);
        auto tokens = prepare_prompt_tokens(env, javaMessages, model, vocab, false, false);
        int contextSize = get_int_field(env, params, "getContextSize");
        const int trainedContextSize = speechDescription || bert ? llama_model_n_ctx_train(model) : 0;
        if (trainedContextSize > 0) contextSize = std::min(contextSize, trainedContextSize);
        int batchSize = get_int_field(env, params, "getBatchSize");
        int microBatchSize = get_int_field(env, params, "getuBatchSize");
        if (contextSize > 0 && batchSize > 0 && microBatchSize > 0) {
            if (tokens.size() > static_cast<size_t>(contextSize)) {
                if (truncateInput != JNI_TRUE) {
                    raise_encoder_context_limit(env, static_cast<jint>(tokens.size()), contextSize, trainedContextSize);
                    return static_cast<jstring>(nullptr);
                }
                const auto endToken = bert ? llama_vocab_sep(vocab) : llama_vocab_eos(vocab);
                fit_encoder_input(tokens, contextSize, llama_vocab_bos(vocab), endToken);
            }
            // Encoder attention needs all input tokens in one batch. Grow the batch only for this request.
            const auto promptSize = static_cast<int>(tokens.size());
            batchSize = std::max(batchSize, promptSize);
            microBatchSize = std::max(microBatchSize, promptSize);
        }
        ContextGuard context{env, create_context(model, contextSize, batchSize, microBatchSize,
            LLAMA_CONTEXT_TYPE_ENCODER)};
        if (!context.value) throw std::runtime_error("Could not create encoder context");

        checkpoint();
        const auto result = run_encoder_inference(context.value, model, tokens);
        checkpoint();
        return to_jstring_safe(env, result);
    });
}

} // namespace

extern "C" {

JNIEXPORT jintArray JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_generateImage(
        JNIEnv * env, jobject, jbyteArray encoder, jbyteArray model, jbyteArray vae, jbyteArray prompt,
        jint width, jint height, jint steps, jfloat shift, jint tokenLimit,
        jint encoderLayers, jint modelLayers, jint seed,
        jint version, jfloat guidance, jbyteArray adapter, jfloat weight,
        jbyteArray clip, jintArray clipTokens, jobjectArray references, jbyteArray t5Tokenizer,
        jint capacity, jboolean imageToImage, jfloat strength, jbyteArray negativePrompt, jobject onStep) {
    return call_with_memory_diagnostics<jintArray>(env, nullptr, [&] {
        flux::Settings settings{width, height, steps, shift, tokenLimit, static_cast<uint32_t>(seed)};
        settings.version = version;
        settings.capacity = capacity;
        settings.image_to_image = imageToImage == JNI_TRUE;
        settings.strength = strength;
        if (onStep) {
            const auto cls = env->GetObjectClass(onStep);
            llama_jni::check_java_exception(env, "Could not read image progress callback");
            const auto accept = env->GetMethodID(cls, "accept", "(I)V");
            env->DeleteLocalRef(cls);
            llama_jni::check_java_exception(env, "Could not resolve image progress callback");
            settings.on_step = [env, onStep, accept](int step) {
                env->CallVoidMethod(onStep, accept, static_cast<jint>(step));
                llama_jni::check_java_exception(env, "Could not report image progress");
            };
        }
        if (negativePrompt) settings.negative_prompt = read_utf8(env, negativePrompt);
        if (t5Tokenizer) settings.t5_tokenizer = read_utf8(env, t5Tokenizer);
        settings.guidance = guidance;
        if (adapter) {
            settings.adapter = read_utf8(env, adapter);
            settings.adapter_weight = weight;
        }
        if (clip) {
            settings.clip = read_utf8(env, clip);
            const int count = clipTokens ? env->GetArrayLength(clipTokens) : 0;
            if (count < 2 || count > 77) throw std::invalid_argument("Invalid CLIP token count");
            settings.clip_tokens.resize(count);
            env->GetIntArrayRegion(clipTokens, 0, count, settings.clip_tokens.data());
            llama_jni::check_java_exception(env, "Could not read CLIP input");
        }
        const int count = references ? env->GetArrayLength(references) : 0;
        if (count > (version == 1 ? 1 : flux::max_references)) throw std::invalid_argument("Too many FLUX input images");
        int remaining = settings.image_to_image ? flux::initial_pixels : flux::reference_pixels;
        for (int i = 0; i < count; ++i) {
            auto row = static_cast<jintArray>(env->GetObjectArrayElement(references, i));
            llama_jni::check_java_exception(env, "Could not read image reference");
            int length = row ? env->GetArrayLength(row) : 0;
            if (length < 3 || length - 2 > remaining) throw std::invalid_argument("Invalid reference size");
            remaining -= length - 2;
            jint dims[2];
            env->GetIntArrayRegion(row, 0, 2, dims);
            llama_jni::check_java_exception(env, "Could not read image size");
            flux::Reference ref{dims[0], dims[1], std::vector<int32_t>(length-2)};
            env->GetIntArrayRegion(row, 2, length-2, ref.pixels.data());
            env->DeleteLocalRef(row);
            llama_jni::check_java_exception(env, "Could not read reference pixels");
            settings.references.emplace_back(std::move(ref));
        }
        auto pixels = flux::generate(read_utf8(env, encoder), read_utf8(env, model), read_utf8(env, vae),
                read_utf8(env, prompt), settings, {encoderLayers, modelLayers},
                inference_checkpoint(env));
        const auto result = env->NewIntArray(pixels.size());
        llama_jni::check_java_exception(env, "Could not allocate FLUX image");
        if (!result) throw std::bad_alloc();
        env->SetIntArrayRegion(result, 0, pixels.size(), pixels.data());
        llama_jni::check_java_exception(env, "Could not copy FLUX image");
        notify_memory_changed(env);
        return result;
    });
}

/**
 * Loads the selected GGUF model from the requested filesystem path.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPath path to the GGUF model
 * @param gpuLayers number of model layers assigned to the GPU
 * @param vocabOnly whether to load only the vocabulary and metadata
 * @return native model pointer, or zero if loading failed
 */
JNIEXPORT jlong JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_loadModelFile(
        JNIEnv* env, jobject obj, jbyteArray modelPath, jint gpuLayers, jboolean vocabOnly, jboolean fitGpu) {
    (void)obj;
    return llama_jni::call<jlong>(env, 0, [&] {
        const auto model = load_model(env, modelPath, gpuLayers, vocabOnly == JNI_TRUE, fitGpu == JNI_TRUE);
        notify_memory_changed(env);
        return reinterpret_cast<jlong>(model);
    });
}

/**
 * Releases a model previously returned by {@code loadModel}.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr native model pointer to release
 */
JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_freeModel(
        JNIEnv* env, jobject obj, jlong modelPtr) {
    (void)obj;
    llama_jni::call_void(env, [&] {
        if (auto* model = reinterpret_cast<llama_model*>(modelPtr)) {
            llama_model_free(model);
            notify_memory_changed(env);
        }
    });
}

/**
 * Initializes global llama.cpp backend resources.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 */
JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_initBackend(JNIEnv* env, jobject obj) {
    (void)obj;
    llama_jni::call_void(env, [] { llama_backend_init(); });
}

/**
 * Applies the ggml log threshold configured in application.yml.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param logLevel configured OFF, DEBUG, INFO, WARN, or ERROR threshold
 */
JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_setLogLevel(
        JNIEnv* env, jobject obj, jstring logLevel) {
    (void)obj;
    llama_jni::call_void(env, [&] { configure_ggml_logging(env, logLevel); });
}

/**
 * Frees global llama.cpp backend resources.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 */
JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_freeBackend(JNIEnv* env, jobject obj) {
    (void)obj;
    llama_jni::call_void(env, [] { llama_backend_free(); });
}

/**
 * Counts the tokens in the formatted prompt using the model's vocabulary.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr loaded model pointer
 * @param javaMessages prompt messages
 * @return token count
 */
JNIEXPORT jint JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_countChatTokens(
        JNIEnv* env, jobject obj, jlong modelPtr, jobject javaMessages) {
    (void)obj;
    return llama_jni::call<jint>(env, -1, [&] {
        const auto* model = reinterpret_cast<llama_model*>(modelPtr);
        if (!model) throw std::invalid_argument("Model is required to count prompt tokens");
        const bool codebookModel = speech_type(model) == SpeechType::Codebooks;
        const auto tokens = prepare_prompt_tokens(env, javaMessages, model,
            llama_model_get_vocab(model), !codebookModel, codebookModel);
        return static_cast<jint>(tokens.size());
    });
}

/** Encodes with explicit overflow handling for interactive clients. */
JNIEXPORT jstring JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_encodeChat(
        JNIEnv* env, jobject obj, jlong modelPtr, jobject params, jobject javaMessages,
        jboolean truncateInput) {
    (void)obj;
    return encode_chat(env, modelPtr, params, javaMessages, truncateInput);
}

/**
 * Generates one response using a temporary inference context.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr loaded model pointer
 * @param params context and sampler settings
 * @param javaMessages prompt messages
 * @param embeddings optional T5 conditioning vectors
 * @param consumer optional receiver of generated chat bytes
 * @return generated response bytes
 */
JNIEXPORT jbyteArray JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_generateReply(
        JNIEnv* env, jobject obj, jlong modelPtr, jobject params, jobject javaMessages,
        jobjectArray embeddings, jobject consumer) {
    (void)obj;
    return call_with_memory_diagnostics<jbyteArray>(env, nullptr, [&] {
        auto* model = reinterpret_cast<llama_model*>(modelPtr);
        if (!model || !params) throw std::invalid_argument("Model and request are required");
        return to_java_bytes(env, generate_with_new_context(env, params, javaMessages, model, embeddings,
            token_piece_callback(env, consumer), inference_checkpoint(env)));
    });
}

/** Projectors contain standalone ggml graphs and have a different lifetime from clip contexts. */
JNIEXPORT jlong JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_loadProjectorFile(
        JNIEnv * env, jobject, jbyteArray path, jint type, jboolean offload) {
    return call_with_memory_diagnostics<jlong>(env, 0, [&] {
        auto projector = std::make_unique<llama_jni::tts::ProjectorWeights>(static_cast<SpeechType>(type),
                read_utf8(env, path), offload == JNI_TRUE, inference_checkpoint(env));
        notify_memory_changed(env);
        return reinterpret_cast<jlong>(projector.release());
    });
}

JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_freeProjector(
        JNIEnv * env, jobject, jlong pointer) {
    llama_jni::call_void(env, [&] {
        delete reinterpret_cast<llama_jni::tts::ProjectorWeights *>(pointer);
        notify_memory_changed(env);
    });
}

/** Validate the registration against the loaded architecture before creating a context. */
JNIEXPORT jstring JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_synthesize(
        JNIEnv* env, jobject, jlong modelPtr, jobject params, jobject messages, jobjectArray embeddings,
        jint requestedType, jint playSteps, jint stride, jfloat repeatPenalty,
        jlong projectorPtr, jbyteArray speaker) {
    return call_with_memory_diagnostics<jstring>(env, nullptr, [&] {
        auto* model = reinterpret_cast<llama_model*>(modelPtr);
        const auto type = speech_type(model);
        if (!params || type == SpeechType::None || static_cast<int>(type) != requestedType) {
            throw std::invalid_argument("The loaded model does not support the requested speech type");
        }
        const auto checkpoint = inference_checkpoint(env);
        checkpoint();
        std::vector<float> pcm;
        switch (type) {
            case SpeechType::Residual:
            case SpeechType::Continuous: {
                if (embeddings) throw std::invalid_argument("This speech model does not accept T5 embeddings");
                const auto * projector = reinterpret_cast<const llama_jni::tts::ProjectorWeights *>(projectorPtr);
                if (!projector || projector->type != type) {
                    throw std::invalid_argument("A matching audio projector is required");
                }
                MessageListGuard prompt{extract_messages(env, messages)};
                ContextGuard context{env, create_speech_context(env, params, model)};
                std::vector<uint8_t> sample(speaker ? env->GetArrayLength(speaker) : 0);
                if (!sample.empty()) {
                    env->GetByteArrayRegion(speaker, 0, sample.size(), reinterpret_cast<jbyte *>(sample.data()));
                    llama_jni::check_java_exception(env, "Could not read voice sample");
                }
                auto generate = type == SpeechType::Residual ? llama_jni::generate_residual_pcm
                                                            : llama_jni::generate_continuous_pcm;
                pcm = generate(context.value, concatenate_message_content(prompt.value),
                        *projector, sample,
                        get_int_field(env, params, "getRngSeed"), get_int_field(env, params, "getMaxTokens"), checkpoint);
                break;
            }
            case SpeechType::Codebooks: {
                if (playSteps < 0 || stride < -1) throw std::invalid_argument("Invalid codec window settings");
                const auto tokens = prepare_prompt_tokens(env, messages, model, llama_model_get_vocab(model), false, true);
                Flattened2DEmbeddings voice(env, embeddings);
                use_compatible_embeddings(model, voice);
                const CrossEmbeddingsGuard conditioning{voice};
                ContextGuard context{env, create_codebook_context(env, params, model, tokens.size())};
                if (!context.value) throw std::runtime_error("Could not create speech context");
                pcm = CodebookGenerator::generate_pcm(env, params, context.value, model, tokens,
                        checkpoint, repeatPenalty, {playSteps, stride});
                if (playSteps > 0) trim_clip_silence(pcm, 44100);
                break;
            }
            default:
                throw std::invalid_argument("Unsupported speech model");
        }
        checkpoint();
        if (pcm.empty()) throw std::runtime_error("Speech generation returned no samples");
        return to_jstring_safe(env, pcm_f32_to_base64_s16le(pcm.data(), pcm.size()));
    });
}

/** Estimates the number of contexts that fit after loading the shared model weights. */
JNIEXPORT jint JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_estimateSpeechConcurrency(
        JNIEnv* env, jobject obj, jlong modelPtr, jobject params, jint budgetMiB,
        jint requested, jint playSteps, jint stride) {
    (void)obj;
    return call_with_memory_diagnostics<jint>(env, 1, [&] {
        auto * model = reinterpret_cast<llama_model *>(modelPtr);
        const auto type = speech_type(model);
        if (type == SpeechType::None || !params || requested < 1 || budgetMiB < 1 || playSteps < 0 ||
                stride < -1) {
            throw std::invalid_argument("Invalid speech memory settings");
        }
        const auto memory = type == SpeechType::Codebooks
                ? codebook_memory(env, params, *static_cast<const llama_model_parler_tts*>(model), playSteps, stride)
                : projected_memory(env, params, model);
        return speech_capacity(memory, budgetMiB, requested);
    });
}

} // extern "C"

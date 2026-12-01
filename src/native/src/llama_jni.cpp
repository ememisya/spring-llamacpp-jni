/**
 * @file llama_jni.cpp
 * JNI entry points and request preparation for the llama.cpp integration.
 */

#include "llama_jni_internal.hpp"
#include "models/models.h"

#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <cstdio>
#include <utility>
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
 * Clears any pending cross-attention embeddings for a Parler context.
 *
 * @param ctx context whose pending embeddings should be cleared, or null for
 *        the thread-local pending registration
 */
extern "C" void parler_tts_clear_cross_embeddings(const llama_context* ctx);

namespace {

enum class LogThreshold { Off, Debug, Info, Warn, Error };

std::atomic<LogThreshold> g_log_threshold{LogThreshold::Warn};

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

void use_compatible_parler_embeddings(const llama_model* model, Flattened2DEmbeddings& embeddings) {
    if (!embeddings.valid || !is_parler_tts(model)) return;

    const auto* parler = static_cast<const llama_model_parler_tts*>(model);
    const auto expected_width = parler->wk_cross.front()->ne[0];
    if (embeddings.cols == expected_width) return;

    const auto warning = "Parler TTS: received " + std::to_string(embeddings.cols) +
        "-wide T5 embeddings, expected " + std::to_string(expected_width) +
        ". Using the GGUF's built-in conditioning.\n";
    filtered_log_callback(GGML_LOG_LEVEL_WARN, warning.c_str(), nullptr);
    embeddings.valid = false;
}

struct PendingParlerCrossGuard {
    bool active = false;

    /**
     * Clears pending embeddings when a new context did not consume them.
     */
    ~PendingParlerCrossGuard() {
        if (active) parler_tts_clear_cross_embeddings(nullptr);
    }
};

struct ContextGuard {
    llama_context* value;

    /**
     * Frees the inference context owned by this guard.
     */
    ~ContextGuard() { if (value) llama_free(value); }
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
 * Tokenizes plain text without adding model chat markers.
 * @param vocab model vocabulary
 * @param text text to tokenize
 * @return token IDs, or an empty vector when tokenization fails
 */
std::vector<llama_token> tokenize_raw_text(const llama_vocab* vocab, const std::string& text) {
    if (!vocab || text.empty()) return {};
    const int32_t capacity = -llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, false, false);
    if (capacity <= 0) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(capacity));
    const int32_t count = llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()),
        tokens.data(), capacity, false, false);
    if (count < 0) return {};
    tokens.resize(static_cast<size_t>(count));
    return tokens;
}

/**
 * Joins all message contents in order with line breaks.
 * @param messages native chat messages
 * @return concatenated message content
 */
std::string concatenate_messages(const std::vector<llama_chat_message>& messages) {
    return concatenate_message_content(messages);
}

/**
 * Selects a templated conversation or plain, newline-separated message text.
 * @param model loaded model
 * @param ctx active context
 * @param messages request messages
 * @param applyTemplate whether to apply the model's chat template
 * @param thinking whether chat-template thinking is enabled
 * @return selected prompt text
 */
std::string select_prompt(
        const llama_model* model,
        llama_context* ctx,
        const std::vector<llama_chat_message>& messages,
        bool applyTemplate,
        bool thinking) {
    return applyTemplate ? apply_chat_template(model, ctx, messages, thinking)
        : concatenate_messages(messages);
}

/**
 * Tokenizes a selected prompt and optionally appends the vocabulary EOS token.
 * @param vocab model vocabulary
 * @param ctx active model context
 * @param prompt selected prompt text
 * @param rawTokenization whether to avoid tokenizer-added special tokens
 * @param appendEos whether to append the vocabulary EOS token
 * @param tokens destination token IDs
 * @return true when tokenization produced at least one token
 */
bool tokenize_selected_prompt(
        const llama_vocab* vocab,
        llama_context* ctx,
        const std::string& prompt,
        bool rawTokenization,
        bool appendEos,
        std::vector<llama_token>& tokens) {
    tokens = rawTokenization ? tokenize_raw_text(vocab, prompt) : tokenize_prompt(vocab, ctx, prompt);
    if (tokens.empty()) return false;
    if (appendEos && llama_vocab_eos(vocab) >= 0) tokens.push_back(llama_vocab_eos(vocab));
    return true;
}

/**
 * Prepares input tokens or throws when the request cannot be tokenized.
 * @param env JNI environment
 * @param javaMessages Java prompt messages
 * @param model loaded model
 * @param ctx active context
 * @param vocab model vocabulary
 * @param applyTemplate whether to apply the model's chat template
 * @param rawTokenization whether to avoid tokenizer-added special tokens
 * @param appendEos whether to append the vocabulary EOS token
 * @param thinking whether chat-template thinking is enabled
 * @param tokens destination token IDs
 */
void prepare_prompt_tokens(
        JNIEnv* env,
        jobject javaMessages,
        const llama_model* model,
        llama_context* ctx,
        const llama_vocab* vocab,
        bool applyTemplate,
        bool rawTokenization,
        bool appendEos,
        bool thinking,
        std::vector<llama_token>& tokens) {
    MessageListGuard messages{extract_messages(env, javaMessages)};
    const std::string prompt = select_prompt(model, ctx, messages.value, applyTemplate, thinking);
    if (prompt.empty()) {
        throw std::invalid_argument("Prompt is empty");
    }
    if (!tokenize_selected_prompt(vocab, ctx, prompt, rawTokenization, appendEos, tokens)) {
        throw std::invalid_argument("Prompt tokenization failed");
    }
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

/**
 * Adds supplied cross-attention embeddings to Parler's pending context.
 * @param model loaded model
 * @param embeddings validated external embeddings
 * @param guard cleanup guard for the pending registration
 */
void register_pending_embeddings(
        const llama_model* model,
        const Flattened2DEmbeddings& embeddings,
        PendingParlerCrossGuard& guard) {
    if (!is_parler_tts(model) || !embeddings.valid) return;
    parler_tts_set_cross_embeddings(
        nullptr, embeddings.flat.data(), embeddings.rows, embeddings.cols);
    guard.active = true;
}

/**
 * Generates chat text using a temporary sampler chain.
 *
 * @param env JNI environment
 * @param params Java request and sampling settings
 * @param ctx active decoder context
 * @param vocab model vocabulary
 * @param model loaded model
 * @param tokens prepared prompt token IDs
 * @return generated text
 */
std::string run_chat_completion(
        JNIEnv* env, jobject params, llama_context* ctx,
        const llama_vocab* vocab, const llama_model* model,
        const std::vector<llama_token>& tokens);

/**
 * Runs inference with a model, prepared request, and native context.
 * @param env JNI environment
 * @param params Java request and generation settings
 * @param ctx active inference context
 * @param vocab model vocabulary
 * @param model loaded model
 * @param tokens prepared prompt token IDs
 * @param isEncoder whether the request explicitly asks for encoder inference
 * @param embeddings optional external T5 embeddings
 * @return generated text, encoder result, or Parler audio data
 * @throws std::invalid_argument for unsupported inputs or model operations
 * @throws std::runtime_error when native inference fails
 */
std::string execute_generation(
        JNIEnv* env,
        jobject params,
        llama_context* ctx,
        const llama_vocab* vocab,
        const llama_model* model,
        const std::vector<llama_token>& tokens,
        jboolean isEncoder,
        const Flattened2DEmbeddings& embeddings) {
    if (embeddings.valid && !is_parler_tts(model)) {
        throw std::invalid_argument("Supplied embeddings require a Parler-TTS model");
    }
    if (is_parler_tts(model)) {
        return run_parler_tts_generation(env, params, ctx, vocab, model, tokens,
            embeddings.valid ? embeddings.flat.data() : nullptr,
            embeddings.valid ? embeddings.rows : 0, embeddings.valid ? embeddings.cols : 0);
    }
    if (isEncoder) return run_encoder_inference(env, params, ctx, vocab, model, tokens, false, false);
    if (llama_model_has_encoder(model)) {
        throw std::invalid_argument("Use the encoder endpoint for models with an encoder");
    }
    return run_chat_completion(env, params, ctx, vocab, model, tokens);
}

/**
 * Generates ordinary text with a temporary sampler.
 * @param env JNI environment
 * @param params Java request and sampling settings
 * @param ctx active decoder context
 * @param vocab model vocabulary
 * @param model loaded model
 * @param tokens prepared prompt token IDs
 * @return generated text
 */
std::string run_chat_completion(
        JNIEnv* env,
        jobject params,
        llama_context* ctx,
        const llama_vocab* vocab,
        const llama_model* model,
        const std::vector<llama_token>& tokens) {
    SamplerGuard sampler{extract_and_create_sampler(env, params, vocab, model)};
    if (!sampler.value) throw std::runtime_error("Could not create generation sampler");
    return run_generation_loop(ctx, sampler.value, vocab, tokens,
        get_int_field(env, params, "getMaxTokens"),
        get_int_field(env, params, "getSoftLimit"),
        get_float_field(env, params, "getSoftLimitPenalty"));
}

/**
 * Creates a context, prepares tokens, and generates one response.
 * @param env JNI environment
 * @param params Java generation settings
 * @param javaMessages Java prompt messages
 * @param model loaded model
 * @param isEncoder whether to run encoder inference
 * @param thinking whether chat-template thinking is enabled
 * @param javaEmbeddings optional T5 embedding matrix
 * @return generated text
 */
std::string generate_with_new_context(
        JNIEnv* env,
        jobject params,
        jobject javaMessages,
        llama_model* model,
        jboolean isEncoder,
        jboolean thinking,
        jobjectArray javaEmbeddings) {
    Flattened2DEmbeddings embeddings(env, javaEmbeddings);
    use_compatible_parler_embeddings(model, embeddings);
    PendingParlerCrossGuard pending;
    register_pending_embeddings(model, embeddings, pending);
    const auto vocab = llama_model_get_vocab(model);
    const bool parlerModel = is_parler_tts(model);
    const int requestedContextSize = get_int_field(env, params, "getContextSize");
    const int trainedContextSize = parlerModel ? llama_model_n_ctx_train(model) : 0;
    const int contextSize = trainedContextSize > 0
        ? std::min(requestedContextSize, trainedContextSize) : requestedContextSize;
    ContextGuard context{create_context(model, contextSize,
        get_int_field(env, params, "getBatchSize"), get_int_field(env, params, "getuBatchSize"))};
    if (!context.value) throw std::runtime_error("Could not create inference context");
    std::vector<llama_token> tokens;
    const bool rawTokenization = parlerModel;
    const bool applyTemplate = !rawTokenization;
    prepare_prompt_tokens(env, javaMessages, model, context.value, vocab,
        applyTemplate, rawTokenization, parlerModel, thinking == JNI_TRUE, tokens);
    return execute_generation(env, params, context.value, vocab, model, tokens, isEncoder, embeddings);
}

/**
 * Generates one response with a caller-owned context.
 * @param env JNI environment
 * @param params Java generation settings
 * @param javaMessages Java prompt messages
 * @param model loaded model
 * @param context caller-owned inference context
 * @param isEncoder whether to run encoder inference
 * @param thinking whether chat-template thinking is enabled
 * @param javaEmbeddings optional T5 embedding matrix
 * @return generated text
 */
std::string generate_with_context(
        JNIEnv* env,
        jobject params,
        jobject javaMessages,
        llama_model* model,
        llama_context* context,
        jboolean isEncoder,
        jboolean thinking,
        jobjectArray javaEmbeddings) {
    Flattened2DEmbeddings embeddings(env, javaEmbeddings);
    use_compatible_parler_embeddings(model, embeddings);
    const auto vocab = llama_model_get_vocab(model);
    std::vector<llama_token> tokens;
    const bool parlerModel = is_parler_tts(model);
    const bool rawTokenization = parlerModel;
    const bool applyTemplate = !rawTokenization;
    prepare_prompt_tokens(env, javaMessages, model, context, vocab,
        applyTemplate, rawTokenization, parlerModel, thinking == JNI_TRUE, tokens);
    return execute_generation(env, params, context, vocab, model, tokens, isEncoder, embeddings);
}

/**
 * Loads a GGUF model from a UTF-8 filesystem path.
 * @param env JNI environment
 * @param modelPath UTF-8 path bytes
 * @param gpuLayers number of layers to offload
 * @return loaded model pointer
 */
llama_model* load_model(JNIEnv* env, jbyteArray modelPath, jint gpuLayers) {
    if (!env || !modelPath) throw std::invalid_argument("Model path is required");
    if (gpuLayers < -1) throw std::invalid_argument("GPU layers must be -1 or non-negative");
    const jsize length = env->GetArrayLength(modelPath);
    if (length == 0) throw std::invalid_argument("Model path is empty");
    std::string path(length, '\0');
    env->GetByteArrayRegion(modelPath, 0, length, reinterpret_cast<jbyte*>(path.data()));
    llama_jni::check_java_exception(env, "Model path could not be read");
    if (path.find('\0') != std::string::npos) throw std::invalid_argument("Invalid model path");
    auto params = llama_model_default_params();
    params.n_gpu_layers = gpuLayers;
    params.no_host = true;
    llama_model* model = llama_model_load_from_file(path.c_str(), params);
    if (!model) throw std::runtime_error("Could not load model: " + path);
    return model;
}

/**
 * Counts prompt tokens using the supplied context.
 * @param env JNI environment
 * @param model loaded model
 * @param context active inference context
 * @param javaMessages Java prompt messages
 * @return token count
 */
jint count_request_tokens(
        JNIEnv* env,
        llama_model* model,
        llama_context* context,
        jobject javaMessages) {
    if (!env || !model || !context || !javaMessages) {
        throw std::invalid_argument("Model, context, and request are required");
    }
    std::vector<llama_token> tokens;
    const bool parlerModel = is_parler_tts(model);
    prepare_prompt_tokens(env, javaMessages, model, context,
        llama_model_get_vocab(model), !parlerModel, parlerModel, parlerModel,
        false, tokens);
    return static_cast<jint>(tokens.size());
}

} // namespace

/**
 * Runs decoder text generation from the model-specific decoder start tokens.
 * @param env JNI environment
 * @param params request and sampling configuration
 * @param ctx active decoder context
 * @param vocab model vocabulary
 * @param model loaded model
 * @param prompt_tokens decoder input tokens
 * @return generated text
 */
std::string run_decoder_generation(
        JNIEnv* env,
        jobject params,
        llama_context* ctx,
        const llama_vocab* vocab,
        const llama_model* model,
        const std::vector<llama_token>& prompt_tokens) {
    return run_chat_completion(env, params, ctx, vocab, model, prompt_tokens);
}

extern "C" {

/**
 * Loads the selected GGUF model from the requested filesystem path.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPath path to the GGUF model
 * @param gpuLayers number of model layers assigned to the GPU
 * @return native model pointer, or zero if loading failed
 */
JNIEXPORT jlong JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_loadModelFile(
        JNIEnv* env, jobject obj, jbyteArray modelPath, jint gpuLayers) {
    (void)obj;
    return llama_jni::call<jlong>(env, 0, [&] {
        return reinterpret_cast<jlong>(load_model(env, modelPath, gpuLayers));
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
        if (auto* model = reinterpret_cast<llama_model*>(modelPtr)) llama_model_free(model);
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
 * Creates an inference context with the requested batching parameters.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr model used to initialize the context
 * @param ctxSize maximum context length
 * @param batchSize maximum decode batch size
 * @param uBatchSize maximum micro-batch size
 * @return native context pointer, or zero if initialization failed
 */
JNIEXPORT jlong JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_createContext(
        JNIEnv* env, jobject obj, jlong modelPtr, jint ctxSize, jint batchSize, jint uBatchSize) {
    (void)obj;
    return llama_jni::call<jlong>(env, 0, [&] {
        if (!modelPtr) throw std::invalid_argument("Model is required to create a context");
        if (ctxSize <= 0 || batchSize <= 0 || uBatchSize <= 0) {
            throw std::invalid_argument("Context, batch, and micro-batch sizes must be positive");
        }
        auto* context = create_context(reinterpret_cast<llama_model*>(modelPtr),
            ctxSize, batchSize, uBatchSize);
        if (!context) throw std::runtime_error("Could not initialize inference context");
        return reinterpret_cast<jlong>(context);
    });
}

/**
 * Releases an inference context previously returned by {@code createContext}.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param ctxPtr native context pointer to release
 */
JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_freeContext(
        JNIEnv* env, jobject obj, jlong ctxPtr) {
    (void)obj;
    llama_jni::call_void(env, [&] {
        if (auto* context = reinterpret_cast<llama_context*>(ctxPtr)) llama_free(context);
    });
}

/**
 * Counts the tokens in the formatted prompt.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr loaded model pointer
 * @param ctxPtr active context pointer
 * @param javaMessages prompt messages
 * @return token count
 */
JNIEXPORT jint JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_countChatTokens(
        JNIEnv* env, jobject obj, jlong modelPtr, jlong ctxPtr, jobject javaMessages) {
    (void)obj;
    return llama_jni::call<jint>(env, -1, [&] {
        return count_request_tokens(env, reinterpret_cast<llama_model*>(modelPtr),
            reinterpret_cast<llama_context*>(ctxPtr), javaMessages);
    });
}

/**
 * Runs encoder inference and optionally decodes using the same context.
 */
JNIEXPORT jstring JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_encodeChat(
        JNIEnv* env, jobject obj, jlong modelPtr, jobject params, jobject javaMessages,
        jboolean applyTemplate, jboolean withEmbeddings, jboolean decode) {
    (void)obj;
    return llama_jni::call<jstring>(env, nullptr, [&] {
        auto* model = reinterpret_cast<llama_model*>(modelPtr);
        if (!model || !params) throw std::invalid_argument("Model and request are required");
        if (!llama_model_has_encoder(model)) {
            throw std::invalid_argument("Model does not support encoder inference");
        }
        if (decode && !llama_model_has_decoder(model)) {
            throw std::invalid_argument("Model does not support decoder inference");
        }

        ContextGuard context{create_context(model, get_int_field(env, params, "getContextSize"),
            get_int_field(env, params, "getBatchSize"), get_int_field(env, params, "getuBatchSize"),
            decode ? LLAMA_CONTEXT_TYPE_DEFAULT : LLAMA_CONTEXT_TYPE_ENCODER)};
        if (!context.value) throw std::runtime_error("Could not create encoder context");

        const auto vocab = llama_model_get_vocab(model);
        std::vector<llama_token> tokens;
        prepare_prompt_tokens(env, javaMessages, model, context.value, vocab,
            applyTemplate == JNI_TRUE, false, false, false, tokens);
        return to_jstring_safe(env, run_encoder_inference(
            env, params, context.value, vocab, model, tokens, withEmbeddings == JNI_TRUE, decode == JNI_TRUE));
    });
}

/**
 * Generates one response using a temporary inference context.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr loaded model pointer
 * @param params context and sampler settings
 * @param javaMessages prompt messages
 * @param isEncoder whether to use encoder inference
 * @param thinking whether the prompt template should enable thinking
 * @param embeddings optional T5 conditioning vectors
 * @return generated response
 */
JNIEXPORT jstring JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_generateChat(
        JNIEnv* env, jobject obj, jlong modelPtr, jobject params, jobject javaMessages,
        jboolean isEncoder, jboolean thinking, jobjectArray embeddings) {
    (void)obj;
    return llama_jni::call<jstring>(env, nullptr, [&] {
        auto* model = reinterpret_cast<llama_model*>(modelPtr);
        if (!model || !params) throw std::invalid_argument("Model and request are required");
        return to_jstring_safe(env, generate_with_new_context(
            env, params, javaMessages, model, isEncoder, thinking, embeddings));
    });
}

/**
 * Generates one response with a caller-owned inference context.
 *
 * @param env JNI environment for the current call
 * @param obj Java bridge instance
 * @param modelPtr loaded model pointer
 * @param ctxPtr existing context pointer
 * @param params context and sampler settings
 * @param javaMessages prompt messages
 * @param isEncoder whether to use encoder inference
 * @param thinking whether the prompt template should enable thinking
 * @param embeddings optional T5 conditioning vectors
 * @return generated response
 */
JNIEXPORT jstring JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_generateChatWithContext(
        JNIEnv* env, jobject obj, jlong modelPtr, jlong ctxPtr, jobject params, jobject javaMessages,
        jboolean isEncoder, jboolean thinking, jobjectArray embeddings) {
    (void)obj;
    return llama_jni::call<jstring>(env, nullptr, [&] {
        auto* model = reinterpret_cast<llama_model*>(modelPtr);
        auto* context = reinterpret_cast<llama_context*>(ctxPtr);
        if (!model || !context || !params) {
            throw std::invalid_argument("Model, context, and request are required");
        }
        return to_jstring_safe(env, generate_with_context(
            env, params, javaMessages, model, context, isEncoder, thinking, embeddings));
    });
}

} // extern "C"

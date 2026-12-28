/**
 * @file context.cpp
 * JNI helpers for Java settings and llama context creation.
 */

#include "llama_jni_internal.hpp"

namespace {

/**
 * Checks whether inference consumes hidden states.
 *
 * @param model loaded model to inspect
 * @return true for an encoder or a speech backbone requiring a projector
 */
bool requires_embeddings(const llama_model* model) {
    const auto type = speech_type(model);
    return model && (llama_model_has_encoder(model) || type == SpeechType::Continuous || type == SpeechType::Residual);
}

/**
 * Builds llama context parameters from the requested sizes and model type.
 *
 * @param model loaded model that will use the context
 * @param contextSize maximum context length
 * @param batchSize maximum decode batch size
 * @param uBatchSize maximum micro-batch size
 * @return configured context parameters
 */
llama_context_params make_context_params(
        const llama_model* model,
        int contextSize,
        int batchSize,
        int uBatchSize) {
    llama_context_params params = llama_context_default_params();
    params.n_ctx = static_cast<uint32_t>(contextSize);
    params.n_batch = static_cast<uint32_t>(batchSize);
    params.n_ubatch = static_cast<uint32_t>(uBatchSize);
    params.embeddings = requires_embeddings(model);
    return params;
}

} // namespace

/**
 * Calls a Java integer getter by name.
 *
 * @param env JNI environment
 * @param obj object containing the getter
 * @param getter Java method name
 * @return getter value
 * @throws std::runtime_error when the Java getter cannot be called
 */
int get_int_field(JNIEnv* env, jobject obj, const char* getter) {
    if (!env || !obj || !getter) throw std::invalid_argument("Java request getter is unavailable");
    jclass cls = env->GetObjectClass(obj);
    if (!cls) {
        llama_jni::check_java_exception(env, "Could not inspect Java request object");
        throw std::runtime_error("Could not inspect Java request object");
    }
    jmethodID mid = env->GetMethodID(cls, getter, "()I");
    if (!mid) {
        env->DeleteLocalRef(cls);
        llama_jni::check_java_exception(env, "Could not resolve Java integer getter");
        throw std::runtime_error(std::string("Missing Java integer getter: ") + getter);
    }
    const jint value = env->CallIntMethod(obj, mid);
    env->DeleteLocalRef(cls);
    llama_jni::check_java_exception(env, "Java integer getter failed");
    return value;
}

/**
 * Calls a Java float getter by name.
 *
 * @param env JNI environment
 * @param obj object containing the getter
 * @param getter Java method name
 * @return getter value
 * @throws std::runtime_error when the Java getter cannot be called
 */
float get_float_field(JNIEnv* env, jobject obj, const char* getter) {
    if (!env || !obj || !getter) throw std::invalid_argument("Java request getter is unavailable");
    jclass cls = env->GetObjectClass(obj);
    if (!cls) {
        llama_jni::check_java_exception(env, "Could not inspect Java request object");
        throw std::runtime_error("Could not inspect Java request object");
    }
    jmethodID mid = env->GetMethodID(cls, getter, "()F");
    if (!mid) {
        env->DeleteLocalRef(cls);
        llama_jni::check_java_exception(env, "Could not resolve Java float getter");
        throw std::runtime_error(std::string("Missing Java float getter: ") + getter);
    }
    const jfloat value = env->CallFloatMethod(obj, mid);
    env->DeleteLocalRef(cls);
    llama_jni::check_java_exception(env, "Java float getter failed");
    return value;
}

/**
 * Creates a llama context with the supplied dimensions.
 *
 * @param model loaded llama model
 * @param contextSize maximum context length
 * @param batchSize decode batch size
 * @param uBatchSize micro-batch size
 * @param type selects the encoder graph or the standard inference context
 * @return created context
 * @throws std::invalid_argument when the model or requested sizes are invalid
 * @throws std::runtime_error when llama.cpp cannot initialize the context
 */
llama_context* create_context(
        llama_model* model,
        int contextSize,
        int batchSize,
        int uBatchSize,
        llama_context_type type) {
    if (!model) throw std::invalid_argument("Model is required to create a context");
    if (contextSize <= 0 || batchSize <= 0 || uBatchSize <= 0) {
        throw std::invalid_argument("Context, batch, and micro-batch sizes must be positive");
    }
    auto params = make_context_params(model, contextSize, batchSize, uBatchSize);
    params.ctx_type = type;
    if (params.embeddings) params.pooling_type = LLAMA_POOLING_TYPE_NONE;
    return llama_init_from_model(model, params);
}

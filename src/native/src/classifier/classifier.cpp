/**
 * @file classifier.cpp
 * Loads and runs the embedded GoEmotions classifier.
 */

#include "llama_jni_internal.hpp"
#include "bert-emotion-classifier.h"

#include <cmath>
#include <cstring>
#include <iomanip>
#include <sstream>

namespace {

constexpr const char* kGoEmotionLabels[] = {
    "admiration", "amusement", "anger", "annoyance", "approval", "caring",
    "confusion", "curiosity", "desire", "disappointment", "disapproval",
    "disgust", "embarrassment", "excitement", "fear", "gratitude", "grief",
    "joy", "love", "nervousness", "optimism", "pride", "realization", "relief",
    "remorse", "sadness", "surprise", "neutral"
};

/**
 * Projects the first token vector through the classifier pooler.
 * @param head classifier projection weights and dimensions
 * @param embeddings row-major token embeddings
 * @return tanh-activated pooled vector
 */
std::vector<float> compute_pooler(
        const ClassifierHead& head, const std::vector<float>& embeddings) {
    std::vector<float> pooled(head.pooler_dim, 0.0f);
    for (int p = 0; p < head.pooler_dim; ++p) {
        float sum = head.pooler_biases[p];
        const float* weights = &head.pooler_weights[p * head.input_dim];
        for (int i = 0; i < head.input_dim; ++i) sum += weights[i] * embeddings[i];
        pooled[p] = std::tanh(sum);
    }
    return pooled;
}

/**
 * Computes the sigmoid probability for one GoEmotions label.
 * @param head classifier output weights and biases
 * @param pooled projected first-token vector
 * @param index output class index
 * @return probability from zero to one
 */
float class_probability(
        const ClassifierHead& head, const std::vector<float>& pooled, int index) {
    float score = head.biases[index];
    const float* weights = &head.weights[index * head.pooler_dim];
    for (int p = 0; p < head.pooler_dim; ++p) score += weights[p] * pooled[p];
    return 1.0f / (1.0f + std::exp(-score));
}

/**
 * Serializes GoEmotions scores using the classifier's label order.
 * @param head classifier weights and output dimensions
 * @param pooled projected first-token vector
 * @return JSON object mapping each GoEmotions label to a percentage
 */
std::string format_go_emotion_scores(
        const ClassifierHead& head, const std::vector<float>& pooled) {
    std::ostringstream output;
    output << std::fixed << std::setprecision(1) << "{";
    for (int index = 0; index < head.num_classes; ++index) {
        if (index) output << ",";
        output << "\"" << kGoEmotionLabels[index] << "\":"
               << class_probability(head, pooled, index) * 100.0f;
    }
    return output.str() + "}";
}

} // namespace

namespace {

/**
 * Reads one scalar from the packed classifier data and advances its cursor.
 *
 * @tparam T scalar type to read
 * @param data current classifier-data cursor
 * @return decoded scalar value
 */
template <typename T>
T read_scalar(const unsigned char*& data) {
    T value{};
    std::memcpy(&value, data, sizeof(T));
    data += sizeof(T);
    return value;
}

/**
 * Reads a contiguous float vector from the packed classifier data.
 *
 * @param data current classifier-data cursor
 * @param count number of float values to read
 * @return decoded values
 */
std::vector<float> read_float_vector(const unsigned char*& data, size_t count) {
    std::vector<float> values(count);
    const size_t bytes = count * sizeof(float);
    std::memcpy(values.data(), data, bytes);
    data += bytes;
    return values;
}

/**
 * Loads classifier dimensions, projection weights, class weights, and biases.
 *
 * @param data beginning of packed classifier data
 * @return populated classifier head
 */
ClassifierHead load_classifier(const unsigned char* data) {
    ClassifierHead head{};
    head.num_classes = read_scalar<int>(data);
    head.input_dim = read_scalar<int>(data);
    head.pooler_dim = read_scalar<int>(data);
    head.pooler_weights = read_float_vector(data, head.pooler_dim * head.input_dim);
    head.pooler_biases = read_float_vector(data, head.pooler_dim);
    head.weights = read_float_vector(data, head.num_classes * head.input_dim);
    head.biases = read_float_vector(data, head.num_classes);
    return head;
}

} // namespace

/**
 * Returns the process-wide BERT emotion classifier weights.
 *
 * @param initial_ptr beginning of the embedded classifier data
 * @return cached classifier head
 */
ClassifierHead& get_classifier(const unsigned char* initial_ptr) {
    static ClassifierHead head = load_classifier(initial_ptr);
    return head;
}

/**
 * Classifies the first token embedding with the requested classifier.
 * @param classifierType supported classifier identifier
 * @param embeddings row-major token embedding matrix
 * @param n_tokens number of embedding rows
 * @param n_embd embedding width
 * @return classifier score JSON
 */
std::string classify_embedding_matrix(
        const std::string& classifierType,
        const std::vector<float>& embeddings,
        int32_t n_tokens,
        int32_t n_embd) {
    if (classifierType != "bert-go-emotion") {
        throw std::invalid_argument("Unknown classifier type");
    }
    if (n_tokens <= 0 || n_embd <= 0 ||
            embeddings.size() != static_cast<size_t>(n_tokens) * n_embd) {
        throw std::invalid_argument("Invalid embedding matrix");
    }
    const ClassifierHead& head = get_classifier(bert_emotion_classifier);
    if (head.num_classes != 28 || head.input_dim != n_embd ||
            head.pooler_dim != head.input_dim) {
        throw std::invalid_argument("Classifier embedding dimensions do not match");
    }
    return format_go_emotion_scores(head, compute_pooler(head, embeddings));
}

namespace {

/**
 * Copies one Java float row into the flattened native embedding vector.
 * @param env JNI environment
 * @param matrix Java two-dimensional float array
 * @param index row to copy
 * @param width shared embedding width, initialized by the first row
 * @param values flattened destination values
 * @return true if the row is nonempty and matches the shared width
 */
bool copy_embedding_row(
        JNIEnv* env, jobjectArray matrix, jsize index,
        int32_t& width, std::vector<float>& values) {
    auto row = static_cast<jfloatArray>(env->GetObjectArrayElement(matrix, index));
    if (!row || env->ExceptionCheck()) return false;
    const jsize rowWidth = env->GetArrayLength(row);
    if (rowWidth <= 0 || (index > 0 && rowWidth != width)) {
        env->DeleteLocalRef(row);
        return false;
    }
    if (index == 0) {
        width = static_cast<int32_t>(rowWidth);
        values.resize(static_cast<size_t>(width) * env->GetArrayLength(matrix));
    }
    env->GetFloatArrayRegion(row, 0, rowWidth,
        values.data() + static_cast<size_t>(index) * width);
    env->DeleteLocalRef(row);
    return !env->ExceptionCheck();
}

/**
 * Copies a Java embedding matrix and verifies its rectangular shape.
 * @param env JNI environment
 * @param matrix Java token-by-dimension float matrix
 * @param values flattened output matrix
 * @param rows output token count
 * @param width output embedding width
 * @return true when the matrix is nonempty and rectangular
 */
bool copy_embedding_matrix(
        JNIEnv* env, jobjectArray matrix, std::vector<float>& values,
        int32_t& rows, int32_t& width) {
    if (!env || !matrix || env->ExceptionCheck()) return false;
    const jsize count = env->GetArrayLength(matrix);
    if (count <= 0) return false;
    for (jsize i = 0; i < count; ++i) {
        if (!copy_embedding_row(env, matrix, i, width, values)) return false;
    }
    rows = static_cast<int32_t>(count);
    return true;
}

/**
 * Returns a Java string containing the classifier result.
 * @param env JNI environment
 * @param value UTF-8 response text
 * @return Java string, or null if JNI cannot allocate it
 */
jstring make_jstring(JNIEnv* env, const std::string& value) {
    if (!env || env->ExceptionCheck()) return nullptr;
    jstring result = env->NewStringUTF(value.c_str());
    if (!result) {
        llama_jni::check_java_exception(env, "Could not allocate classifier response string");
        throw std::runtime_error("Could not allocate classifier response string");
    }
    return result;
}

} // namespace

extern "C" {

/**
 * Runs a named classifier over embeddings supplied by the Java caller.
 * @param env JNI environment for this call
 * @param obj Java bridge instance
 * @param type classifier identifier such as bert-go-emotion
 * @param javaEmbeddings token-by-dimension embedding matrix
 * @return classifier score JSON
 */
JNIEXPORT jstring JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_classifyEmbeddings(
        JNIEnv* env, jobject obj, jstring type, jobjectArray javaEmbeddings) {
    (void)obj;
    return llama_jni::call<jstring>(env, nullptr, [&] {
        if (!type || !javaEmbeddings) {
            throw std::invalid_argument("Classifier type and embeddings are required");
        }
        const char* chars = env->GetStringUTFChars(type, nullptr);
        if (!chars) return static_cast<jstring>(nullptr);
        const std::string classifierType(chars);
        env->ReleaseStringUTFChars(type, chars);
        std::vector<float> embeddings;
        int32_t rows = 0;
        int32_t width = 0;
        if (!copy_embedding_matrix(env, javaEmbeddings, embeddings, rows, width)) {
            if (env->ExceptionCheck()) return static_cast<jstring>(nullptr);
            throw std::invalid_argument("Invalid embedding matrix");
        }
        return make_jstring(env,
            classify_embedding_matrix(classifierType, embeddings, rows, width));
    });
}

} // extern "C"

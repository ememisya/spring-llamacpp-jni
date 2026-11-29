/**
 * @file messages.cpp
 * Converts Java chat messages and applies llama.cpp chat templates.
 */

#include "llama_jni_internal.hpp"

#include <cctype>
#include <cstdlib>

#ifdef _WIN32
    #define STRDUP _strdup
#else
    #define STRDUP strdup
#endif

namespace {

struct MessageAccessors {
    jmethodID role = nullptr;
    jmethodID content = nullptr;
    jmethodID enumName = nullptr;
};

struct MessageListCleanup {
    std::vector<llama_chat_message>* value;
    /** Releases extracted message strings when list conversion fails. */
    ~MessageListCleanup() { if (value) free_messages(*value); }
};

/**
 * Loads Java method IDs used to read role and content from ChatMessage values.
 *
 * @param env JNI environment
 * @param methods destination for the resolved method IDs
 * @return true when all required methods were found
 */
bool load_message_accessors(JNIEnv* env, MessageAccessors& methods) {
    jclass messageClass = env->FindClass("com/ememisya/llamacpp/domain/ChatMessage");
    jclass roleClass = env->FindClass("com/ememisya/llamacpp/ChatMessageRole");
    if (!messageClass || !roleClass) {
        if (messageClass) env->DeleteLocalRef(messageClass);
        if (roleClass) env->DeleteLocalRef(roleClass);
        llama_jni::check_java_exception(env, "Could not find Java chat message classes");
        throw std::runtime_error("Could not find Java chat message classes");
    }
    methods.role = env->GetMethodID(messageClass, "getRole", "()Lcom/ememisya/llamacpp/ChatMessageRole;");
    methods.content = env->GetMethodID(messageClass, "getContent", "()Ljava/lang/String;");
    methods.enumName = env->GetMethodID(roleClass, "name", "()Ljava/lang/String;");
    env->DeleteLocalRef(messageClass);
    env->DeleteLocalRef(roleClass);
    llama_jni::check_java_exception(env, "Could not resolve Java chat message accessors");
    if (!methods.role || !methods.content || !methods.enumName) {
        throw std::runtime_error("Could not resolve Java chat message accessors");
    }
    return true;
}

/**
 * Gets the message list from a Java ChatParams object.
 *
 * @param env JNI environment
 * @param params Java request object
 * @return Java message list, or null if the getter cannot be called
 */
jobject get_message_list(JNIEnv* env, jobject params) {
    jclass paramsClass = env->GetObjectClass(params);
    if (!paramsClass) {
        llama_jni::check_java_exception(env, "Could not inspect Java request object");
        throw std::runtime_error("Could not inspect Java request object");
    }
    jmethodID getter = env->GetMethodID(paramsClass, "getMessages", "()Ljava/util/List;");
    if (!getter) {
        env->DeleteLocalRef(paramsClass);
        llama_jni::check_java_exception(env, "Could not resolve the Java messages getter");
        throw std::runtime_error("Java request has no messages getter");
    }
    jobject result = env->CallObjectMethod(params, getter);
    env->DeleteLocalRef(paramsClass);
    llama_jni::check_java_exception(env, "Java messages getter failed");
    return result;
}

/**
 * Loads size and indexed access methods from a Java message list.
 *
 * @param env JNI environment
 * @param list Java list object
 * @param size destination for the list-size method ID
 * @param get destination for the indexed-get method ID
 * @return true when both methods were found
 */
bool load_list_accessors(JNIEnv* env, jobject list, jmethodID& size, jmethodID& get) {
    jclass listClass = env->GetObjectClass(list);
    if (!listClass) {
        llama_jni::check_java_exception(env, "Could not inspect Java message list");
        throw std::runtime_error("Could not inspect Java message list");
    }
    size = env->GetMethodID(listClass, "size", "()I");
    get = env->GetMethodID(listClass, "get", "(I)Ljava/lang/Object;");
    env->DeleteLocalRef(listClass);
    llama_jni::check_java_exception(env, "Could not resolve Java message list accessors");
    if (!size || !get) throw std::runtime_error("Could not resolve Java message list accessors");
    return true;
}

/**
 * Copies a Java enum role name into lowercase native storage.
 *
 * @param env JNI environment
 * @param message Java ChatMessage object
 * @param methods resolved ChatMessage and role-enum accessors
 * @return heap-allocated lowercase role, or null on failure
 */
char* read_role(JNIEnv* env, jobject message, const MessageAccessors& methods) {
    jobject value = env->CallObjectMethod(message, methods.role);
    llama_jni::check_java_exception(env, "Could not read Java message role");
    if (!value) throw std::invalid_argument("Chat message role is required");
    jstring name = static_cast<jstring>(env->CallObjectMethod(value, methods.enumName));
    env->DeleteLocalRef(value);
    llama_jni::check_java_exception(env, "Could not read Java message role name");
    if (!name) throw std::invalid_argument("Chat message role is required");
    const char* chars = env->GetStringUTFChars(name, nullptr);
    if (!chars) {
        env->DeleteLocalRef(name);
        llama_jni::check_java_exception(env, "Could not read Java message role text");
        throw std::runtime_error("Could not read Java message role text");
    }
    std::string role(chars);
    env->ReleaseStringUTFChars(name, chars);
    env->DeleteLocalRef(name);
    for (char& ch : role) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    char* result = STRDUP(role.c_str());
    if (!result) throw std::bad_alloc();
    return result;
}

/**
 * Copies message content into heap-allocated native storage.
 *
 * @param env JNI environment
 * @param message Java ChatMessage object
 * @param methods resolved ChatMessage accessors
 * @return heap-allocated content, or null on failure
 */
char* read_content(JNIEnv* env, jobject message, const MessageAccessors& methods) {
    jstring value = static_cast<jstring>(env->CallObjectMethod(message, methods.content));
    llama_jni::check_java_exception(env, "Could not read Java message content");
    if (!value) throw std::invalid_argument("Chat message content is required");
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) {
        env->DeleteLocalRef(value);
        llama_jni::check_java_exception(env, "Could not read Java message content text");
        throw std::runtime_error("Could not read Java message content text");
    }
    char* content = STRDUP(chars);
    env->ReleaseStringUTFChars(value, chars);
    env->DeleteLocalRef(value);
    if (!content) throw std::bad_alloc();
    return content;
}

/**
 * Extracts a Java ChatMessage into native role and content strings.
 *
 * @param env JNI environment
 * @param message Java ChatMessage object
 * @param methods resolved ChatMessage and role-enum accessors
 * @return extracted native message
 */
llama_chat_message read_message(
        JNIEnv* env,
        jobject message,
        const MessageAccessors& methods) {
    llama_chat_message result{read_role(env, message, methods), nullptr};
    try {
        result.content = read_content(env, message, methods);
    } catch (...) {
        std::free(const_cast<char*>(result.role));
        throw;
    }
    if (!result.role || !result.content) {
        std::free(const_cast<char*>(result.role));
        std::free(const_cast<char*>(result.content));
        return {nullptr, nullptr};
    }
    return result;
}

/**
 * Reads one indexed Java message and appends it to the native list.
 *
 * @param env JNI environment
 * @param list Java message list
 * @param getter resolved list indexed-get method ID
 * @param index message index to read
 * @param methods resolved message accessors
 * @param output destination native message list
 */
void append_message(
        JNIEnv* env,
        jobject list,
        jmethodID getter,
        jint index,
        const MessageAccessors& methods,
        std::vector<llama_chat_message>& output) {
    jobject message = env->CallObjectMethod(list, getter, index);
    llama_jni::check_java_exception(env, "Could not read Java chat message");
    if (!message) throw std::invalid_argument("Chat message must not be null");
    llama_chat_message result = read_message(env, message, methods);
    env->DeleteLocalRef(message);
    if (!result.role || !result.content) throw std::invalid_argument("Could not read chat message");
    try {
        output.push_back(result);
    } catch (...) {
        std::free(const_cast<char*>(result.role));
        std::free(const_cast<char*>(result.content));
        throw;
    }
}

/**
 * Concatenates message content for models without a chat template.
 *
 * @param messages native chat messages
 * @return concatenated message content
 */
std::string concatenate_fallback_messages(const std::vector<llama_chat_message>& messages) {
    std::string result;
    for (size_t i = 0; i < messages.size(); ++i) {
        if (i) result.push_back('\n');
        if (messages[i].content) result.append(messages[i].content);
    }
    return result;
}

/**
 * Applies the chat template again after enlarging its output buffer if needed.
 *
 * @param tmpl model chat-template source
 * @param messages native messages to format
 * @param buffer destination template buffer
 * @return formatted length, or a negative value on failure
 */
int32_t resize_and_apply_template(
        const char* tmpl,
        const std::vector<llama_chat_message>& messages,
        std::vector<char>& buffer) {
    int32_t length = llama_chat_apply_template(
        tmpl, messages.data(), messages.size(), true, buffer.data(), buffer.size());
    if (length <= static_cast<int32_t>(buffer.size())) return length;
    buffer.resize(static_cast<size_t>(length));
    return llama_chat_apply_template(
        tmpl, messages.data(), messages.size(), true, buffer.data(), buffer.size());
}

} // namespace

/**
 * Joins native message contents for the no-template encoder path.
 *
 * @param messages native chat messages
 * @return message contents separated by line breaks
 */
std::string concatenate_message_content(const std::vector<llama_chat_message>& messages) {
    return concatenate_fallback_messages(messages);
}

/**
 * Extracts Java ChatParams messages for llama.cpp.
 *
 * @param env JNI environment
 * @param chatParamsObj Java request object
 * @return native message list; call free_messages when finished
 */
std::vector<llama_chat_message> extract_messages(JNIEnv* env, jobject chatParamsObj) {
    std::vector<llama_chat_message> output;
    MessageListCleanup cleanup{&output};
    if (!env || !chatParamsObj) throw std::invalid_argument("Chat request is required");
    jobject list = get_message_list(env, chatParamsObj);
    if (!list) throw std::invalid_argument("Chat messages are required");
    MessageAccessors methods;
    load_message_accessors(env, methods);
    jmethodID size = nullptr;
    jmethodID get = nullptr;
    load_list_accessors(env, list, size, get);
    const jint count = env->CallIntMethod(list, size);
    llama_jni::check_java_exception(env, "Could not read Java message list size");
    if (count <= 0) throw std::invalid_argument("At least one chat message is required");
    for (jint i = 0; i < count; ++i) append_message(env, list, get, i, methods, output);
    env->DeleteLocalRef(list);
    cleanup.value = nullptr;
    return output;
}

/**
 * Frees copied Java role and content strings.
 *
 * @param messages native message list
 */
void free_messages(std::vector<llama_chat_message>& messages) {
    for (auto& message : messages) {
        std::free(const_cast<char*>(message.role));
        std::free(const_cast<char*>(message.content));
    }
    messages.clear();
}

/**
 * Applies a model chat template, or concatenates messages when none exists.
 *
 * @param model loaded llama model
 * @param ctx active llama context
 * @param messages chat messages to format
 * @param thinking whether thinking output is enabled
 * @return formatted prompt, or empty text if template application fails
 */
std::string apply_chat_template(
        const llama_model* model,
        llama_context* ctx,
        const std::vector<llama_chat_message>& messages,
        bool thinking) {
    const char* tmpl = llama_model_chat_template(model, nullptr);
    if (!tmpl) return concatenate_message_content(messages);
    std::vector<char> buffer(llama_n_ctx(ctx));
    const int32_t length = resize_and_apply_template(tmpl, messages, buffer);
    if (length < 0) return {};
    std::string result(buffer.data(), static_cast<size_t>(length));
    if (!thinking && std::strstr(tmpl, "enable_thinking is defined")) {
        result += "<think>\n\n</think>\n\n";
    }
    return result;
}

/**
 * Applies the chat template with thinking enabled.
 *
 * @param model loaded llama model
 * @param ctx active llama context
 * @param messages chat messages to format
 * @return formatted prompt
 */
inline std::string apply_chat_template(
        const llama_model* model,
        llama_context* ctx,
        const std::vector<llama_chat_message>& messages) {
    return apply_chat_template(model, ctx, messages, true);
}

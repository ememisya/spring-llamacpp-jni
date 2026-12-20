#pragma once

#include "llama_jni_internal.hpp"
#include "ggml-cpp.h"
#include <fstream>
#include <map>

namespace llama_jni {

// Safetensors dimensions are stored outermost first. GGUF uses the reverse order.
class Weights {
    struct Entry {
        std::vector<int64_t> shape;
        uint64_t start, size;
        ggml_type type;
        bool fp8 = false;
    };
    std::ifstream file;
    void read(uint64_t start, void * dest, size_t size);
public:
    std::map<std::string, Entry> entries;
    std::map<std::string, float> metadata;
    explicit Weights(const std::string & path);
    void load(const std::string & key, const std::vector<int64_t> & shape, std::vector<float> & values);
    void load_matrix(const std::string & key, ggml_tensor * dest);
    ggml_backend_buffer_ptr upload(ggml_context * weights, ggml_backend_t backend,
            const InferenceCheckpoint & checkpoint);
};

} // namespace llama_jni

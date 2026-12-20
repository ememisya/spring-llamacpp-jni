#include "flux.hpp"
#include "util/weights.hpp"
#include "common/base64.hpp"
#include "vendor/nlohmann/json.hpp"

namespace flux {
namespace {
constexpr int width = 4096;
constexpr int layers = 24;
constexpr int vocab_size = 32128;

// The safetensors export has no SentencePiece metadata. Supply the standard
// T5 unigram vocabulary to llama.cpp, including its normalization table.
void configure_t5(gguf_context * meta, const std::string & tokenizer) {
    gguf_set_val_str(meta, "general.architecture", "t5encoder");
    gguf_set_val_u32(meta, "t5encoder.context_length", 512);
    gguf_set_val_u32(meta, "t5encoder.embedding_length", width);
    gguf_set_val_u32(meta, "t5encoder.feed_forward_length", 10240);
    gguf_set_val_u32(meta, "t5encoder.block_count", layers);
    gguf_set_val_u32(meta, "t5encoder.attention.head_count", 64);
    gguf_set_val_u32(meta, "t5encoder.attention.key_length", 64);
    gguf_set_val_u32(meta, "t5encoder.attention.value_length", 64);
    gguf_set_val_u32(meta, "t5encoder.attention.relative_buckets_count", 32);
    gguf_set_val_u32(meta, "t5encoder.vocab_size", vocab_size);
    gguf_set_val_f32(meta, "t5encoder.attention.layer_norm_rms_epsilon", 1e-6f);
    gguf_set_val_bool(meta, "t5encoder.attention.causal", false);
    gguf_set_val_str(meta, "tokenizer.ggml.model", "t5");
    gguf_set_val_bool(meta, "tokenizer.ggml.add_space_prefix", true);
    gguf_set_val_bool(meta, "tokenizer.ggml.remove_extra_whitespaces", true);
    auto data = nlohmann::json::parse(tokenizer);
    const auto cmap = base64::decode(data.at("normalizer").at("precompiled_charsmap").get<std::string>());
    gguf_set_arr_data(meta, "tokenizer.ggml.precompiled_charsmap", GGUF_TYPE_UINT8, cmap.data(), cmap.size());
    std::vector<std::string> pieces;
    std::vector<float> scores(vocab_size);
    std::vector<int32_t> types(vocab_size, LLAMA_TOKEN_TYPE_UNUSED);
    for (const auto & item : data.at("model").at("vocab")) {
        scores.at(pieces.size()) = item.at(1).get<float>();
        types.at(pieces.size()) = LLAMA_TOKEN_TYPE_NORMAL;
        pieces.emplace_back(item.at(0).get<std::string>());
    }
    for (const auto & token : data.at("added_tokens")) {
        types.at(token.at("id").get<size_t>()) = LLAMA_TOKEN_TYPE_CONTROL;
    }
    types[2] = LLAMA_TOKEN_TYPE_UNKNOWN;
    while (pieces.size() < vocab_size) pieces.push_back("[UNUSED_" + std::to_string(pieces.size()) + "]");
    std::vector<const char *> tokens;
    for (const auto & piece : pieces) tokens.push_back(piece.c_str());
    gguf_set_arr_str(meta, "tokenizer.ggml.tokens", tokens.data(), tokens.size());
    gguf_set_arr_data(meta, "tokenizer.ggml.scores", GGUF_TYPE_FLOAT32, scores.data(), scores.size());
    gguf_set_arr_data(meta, "tokenizer.ggml.token_type", GGUF_TYPE_INT32, types.data(), types.size());
}

// Populate llama.cpp's existing T5 encoder in place. No converted checkpoint
// or full precision copy of the model is written to disk.
struct T5Source {
    llama_jni::Weights weights;
    const InferenceCheckpoint & checkpoint;
    std::map<std::string, std::string> names;

    void set(ggml_tensor * t) {
        checkpoint();
        const auto & key = names.at(t->name);
        if (t->type == GGML_TYPE_BF16) return weights.load_matrix(key, t);
        std::vector<float> values(ggml_nelements(t));
        if (ggml_is_vector(t)) weights.load(key, {t->ne[0]}, values);
        else weights.load(key, {t->ne[1], t->ne[0]}, values);
        ggml_backend_tensor_set(t, values.data(), 0, ggml_nbytes(t));
    }
};
} // namespace

Model load_t5_safetensors(const std::string & path, const std::string & tokenizer, int gpu_layers,
        Graph & graph, const InferenceCheckpoint & checkpoint) {
    T5Source source{llama_jni::Weights(path), checkpoint, {}};
    gguf_context_ptr meta(gguf_init_empty());
    configure_t5(meta.get(), tokenizer);
    ggml_context_ptr desc(ggml_init({300 * ggml_tensor_overhead(), nullptr, true}));
    auto register_weight = [&](const std::string & name, const std::string & key, int in = 0, int out = 0) {
        const std::string full = name + ".weight";
        source.names[full] = key + ".weight";
        if (!source.weights.entries.count(key + ".weight")) throw std::invalid_argument("Missing T5-XXL tensor " + key);
        if (in) {
            auto t = ggml_new_tensor_2d(desc.get(), GGML_TYPE_BF16, in, out);
            gguf_add_tensor(meta.get(), ggml_set_name(t, full.c_str()));
        }
    };
    const auto embedding = source.weights.entries.count("shared.weight") ? "shared" : "encoder.embed_tokens";
    register_weight("token_embd", embedding, width, vocab_size);
    register_weight("output", embedding, width, vocab_size);
    register_weight("enc.output_norm", "encoder.final_layer_norm");
    for (int i = 0; i < layers; ++i) {
        const auto p = "enc.blk." + std::to_string(i) + ".";
        const auto block = "encoder.block." + std::to_string(i) + ".layer.";
        register_weight(p+"attn_norm", block+"0.layer_norm");
        register_weight(p+"attn_rel_b", "encoder.block.0.layer.0.SelfAttention.relative_attention_bias");
        for (std::string key : {"q", "k", "v", "o"}) {
            register_weight(p+"attn_"+key, block+"0.SelfAttention."+key, width, width);
        }
        register_weight(p+"ffn_norm", block+"1.layer_norm");
        register_weight(p+"ffn_gate", block+"1.DenseReluDense.wi_0", width, 10240);
        register_weight(p+"ffn_up", block+"1.DenseReluDense.wi_1", width, 10240);
        register_weight(p+"ffn_down", block+"1.DenseReluDense.wo", 10240, width);
    }
    auto params = llama_model_default_params();
    params.devices = graph.devices;
    params.load_mode = LLAMA_LOAD_MODE_NONE;
    params.use_extra_bufts = false;
    params.no_host = true;
    params.n_gpu_layers = graph.gpu ? gpu_layers : 0;
    if (params.n_gpu_layers < 0) {
        size_t available, total;
        ggml_backend_dev_memory(graph.devices[0], &available, &total);
        constexpr size_t reserve = 1536ULL << 20;
        constexpr size_t block_size = (4ULL * width * width + 3ULL * width * 10240) * sizeof(ggml_bf16_t);
        params.n_gpu_layers = available <= reserve ? 0 : 1 + std::min<size_t>(layers, (available-reserve)/block_size);
    }
    auto populate = [](ggml_tensor * t, void * ud) { static_cast<T5Source *>(ud)->set(t); };
    Model model(llama_model_init_from_user(meta.get(), populate, &source, params), llama_model_free);
    if (!model) throw std::runtime_error("Could not initialize the T5-XXL safetensors encoder");
    return model;
}
} // namespace flux

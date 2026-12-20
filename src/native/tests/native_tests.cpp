/**
 * Model-free and fixture-backed tests for the JNI support library.
 */

#include "llama_jni_internal.hpp"
#include "bert-emotion-classifier.h"
#include "codebook.hpp"
#include "ggml-cpp.h"
#include "llama-flux.h"
#include "image/adapter.hpp"
#include <fstream>
#include <filesystem>
#include <chrono>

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

/** Builds the full FLUX graph from virtual weights without allocating the 5.6B parameters. */
void test_flux_graph(bool base) {
    gguf_context_ptr metadata(gguf_init_empty());
    gguf_set_val_str(metadata.get(), "general.architecture", "flux");
    auto params = llama_model_default_params();
    params.no_alloc = true;
    params.n_gpu_layers = 0;
    auto load = [&] {
        return std::unique_ptr<llama_model, decltype(&llama_model_free)>(
                llama_model_init_from_user(metadata.get(), nullptr, nullptr, params), llama_model_free);
    };
    require(!load(), "an unrelated flux checkpoint should not load as FLUX.3");
    llama_diffusion_context graph(false, 65536);
    auto ctx = graph.get_ctx();
    if (!base) {
        gguf_add_tensor(metadata.get(), ggml_set_name(ggml_new_tensor_2d(ctx, GGML_TYPE_BF16, 256, 3072),
                "model.diffusion_model.ref_time_in.in_layer.weight"));
    }
    gguf_add_tensor(metadata.get(), ggml_set_name(ggml_new_tensor_2d(ctx, GGML_TYPE_Q8_0, 3072, 3072),
            base ? "single_blocks.27.q_proj.weight" : "model.diffusion_model.single_blocks.27.q_proj.weight"));

    auto model = load();
    require(model && llama_model_is_diffusion(model.get()), "expected a diffusion architecture");
    require(llama_model_n_embd(model.get()) == 3072 && llama_model_n_layer(model.get()) == 33,
            "expected five early and 28 shared layers");
    require(llama_vocab_type(llama_model_get_vocab(model.get())) == LLAMA_VOCAB_TYPE_NONE,
            "FLUX.3 has no text tokenizer");
    auto latents = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 128, 256);
    auto features = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 20480, 80);
    auto times = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 256, 3);
    auto positions = ggml_new_tensor_2d(ctx, GGML_TYPE_I32, 256 + 80, 3);
    auto velocity = llama_flux_velocity(model.get(), graph, latents, features, times, positions);
    require(ggml_are_same_shape(latents, velocity), "FLUX must predict one velocity per latent");
    require_throws<std::invalid_argument>([&] {
        llama_flux_velocity(model.get(), graph, latents, features, times, nullptr);
    }, "FLUX must reject missing position IDs");
    auto refs = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 128, 16);
    auto extended = ggml_new_tensor_2d(ctx, GGML_TYPE_I32, 256 + 16 + 80, 3);
    auto conditioned = llama_flux_velocity(model.get(), graph, latents, features, times, extended, {refs});
    require(ggml_are_same_shape(latents, conditioned), "references must not add output patches");
    require_throws<std::invalid_argument>([&] {
        llama_flux_velocity(model.get(), graph, latents, features, times, positions, {refs});
    }, "reference patches require their own positions");
}

/** Target and text stay at time zero. Each reference has its own time and patch grid. */
void test_reference_positions() {
    flux::Settings settings{64, 64, 4, 6.5f, 512, 42};
    settings.version = 2;
    settings.references = {{32, 16, {}}, {16, 32, {}}};
    constexpr int length = 16 + 4 + 2;
    auto ids = flux::position_ids(settings, 4, 2);
    require(ids.size() == 4 * length, "FLUX.2 requires four position coordinates with references");
    require(ids[15] == 0 && ids[16] == 10 && ids[17] == 10 && ids[18] == 20 && ids[19] == 20 && ids[20] == 0,
            "FLUX.2 reference time IDs must increase by ten");
    require(ids[length + 19] == 1 && ids[2*length + 17] == 1 && ids[2*length + 18] == 0,
            "reference grids must restart at the origin");
    require(ids[3*length + 19] == 0 && ids[3*length + 20] == 0 && ids[3*length + 21] == 1,
            "text positions must follow reference patches");
    settings.version = 3;
    ids = flux::position_ids(settings, 4, 2);
    require(ids.size() == 3 * length && ids[2*length + 16] == -1 && ids[2*length + 18] == -2,
            "FLUX.3 must retain negative sequence IDs");
    settings.version = 1;
    settings.references.resize(1);
    ids = flux::position_ids(settings, 2, 2);
    constexpr int first_length = 16 + 2 + 2;
    require(ids.size() == 3 * first_length && ids[15] == 0 && ids[16] == 1 && ids[17] == 1 && ids[18] == 0 &&
            ids[first_length + 17] == 0 && ids[2*first_length + 17] == 1,
            "FLUX.1 must place reference patches on their own grid at time one");
}

/** Exercise all joint-attention layouts without allocating a checkpoint. */
void test_joint_graph(int version, int hidden, int layers, int features, bool guidance, int references = 0) {
    const bool first = version == 1;
    llama_diffusion_context graph(false);
    auto ctx = graph.get_ctx();
    gguf_context_ptr metadata(gguf_init_empty());
    gguf_set_val_str(metadata.get(), "general.architecture", "flux");
    gguf_add_tensor(metadata.get(), ggml_set_name(ggml_new_tensor_2d(ctx, GGML_TYPE_BF16,
            first ? 64 : 128, hidden), "img_in.weight"));
    if (first) gguf_add_tensor(metadata.get(), ggml_set_name(ggml_new_tensor_2d(ctx, GGML_TYPE_BF16,
            768, 3072), "vector_in.in_layer.weight"));
    auto params = llama_model_default_params();
    params.no_alloc = true;
    params.n_gpu_layers = 0;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
            llama_model_init_from_user(metadata.get(), nullptr, nullptr, params), llama_model_free);
    require(llama_flux_version(model.get()) == version, "incorrect FLUX dev family");
    require(llama_model_n_layer(model.get()) == layers, "incorrect dev block count");
    require(llama_model_n_embd(model.get()) == hidden, "incorrect dev hidden size");
    auto img = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, first ? 64 : 128, 64);
    auto text = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, features, 512);
    auto times = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 256, 3);
    const int ref_patches = references * 4;
    auto positions = ggml_new_tensor_2d(ctx, GGML_TYPE_I32, 576 + ref_patches, llama_flux::position_axes(version, references != 0));
    llama_flux_inputs inputs;
    if (references) {
        inputs.references = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, img->ne[0], ref_patches);
        auto * incomplete = ggml_new_tensor_2d(ctx, GGML_TYPE_I32, 576 + ref_patches, positions->ne[1] - 1);
        require_throws<std::invalid_argument>([&] {
            llama_flux_velocity(model.get(), graph, img, text, times, incomplete, inputs);
        }, "references require a separate time axis");
    }
    if (first) {
        require_throws<std::invalid_argument>([&] {
            llama_flux_velocity(model.get(), graph, img, text, times, positions);
        }, "FLUX.1 requires CLIP-L pooling");
        inputs.pooled = ggml_new_tensor_1d(ctx, GGML_TYPE_F32, 768);
    }
    struct ProjectionProbe final : llama_diffusion_adapter {
        bool attention = false, feed_forward = false, single = false, guidance = false;
        ggml_tensor * apply(ggml_context *, ggml_tensor * w, ggml_tensor *, ggml_tensor * base) override {
            const std::string name = w->name;
            guidance |= name == "guidance_in.in_layer.weight";
            attention |= name == "double_blocks.0.img_attn.qkv.weight";
            feed_forward |= name == "double_blocks.0.txt_mlp.2.weight";
            single |= name == "single_blocks.0.linear1.weight";
            return base;
        }
    } probe;
    inputs.adapter = &probe;
    auto velocity = llama_flux_velocity(model.get(), graph, img, text, times, positions, inputs);
    require(ggml_are_same_shape(img, velocity), "dev graph must output image velocities only");
    require(probe.guidance == guidance, "incorrect embedded guidance selection");
    require(probe.attention && probe.feed_forward && probe.single, "dev graph skipped adapter projections");
    const auto workspace = graph.workspace_size(velocity, ggml_backend_get_device(graph.cpu.get()));
    require(workspace > ggml_nbytes(img) && workspace < (1ULL << 30),
            "workspace must include activations and exclude model weights");
    int attention_blocks = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph.get_graph()); ++i) {
        const auto * node = ggml_graph_node(graph.get_graph(), i);
        if (node->op == GGML_OP_FLASH_ATTN_EXT) {
            ++attention_blocks;
            require(node->src[0]->ne[1] == 576 + ref_patches, "joint attention must include every reference patch");
        }
    }
    require(attention_blocks == llama_model_n_layer(model.get()), "expected joint attention in each dev block");
}

struct AdapterFile {
    const std::filesystem::path path = std::filesystem::temp_directory_path() / ("flux-test-" +
            std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()) + ".safetensors");

    AdapterFile(const std::string & header, const std::vector<float> & weights, ggml_type type = GGML_TYPE_F32) {
        const uint64_t size = header.size();
        std::ofstream file(path, std::ios::binary);
        file.write(reinterpret_cast<const char *>(&size), sizeof(size));
        file << header;
        if (type == GGML_TYPE_BF16) {
            std::vector<ggml_bf16_t> packed(weights.size());
            ggml_fp32_to_bf16_row(weights.data(), packed.data(), packed.size());
            file.write(reinterpret_cast<const char *>(packed.data()), packed.size() * sizeof(ggml_bf16_t));
        } else {
            file.write(reinterpret_cast<const char *>(weights.data()), weights.size() * sizeof(float));
        }
    }

    ~AdapterFile() { std::error_code ec; std::filesystem::remove(path, ec); }
};

/** Check split Q/V updates on a fused projection, including rank and multiplier. */
void test_flux_adapter() {
    AdapterFile file(R"({
        "transformer.transformer_blocks.0.attn.to_q.lora_A.weight":{"dtype":"F32","shape":[1,2],"data_offsets":[0,8]},
        "transformer.transformer_blocks.0.attn.to_q.lora_B.weight":{"dtype":"F32","shape":[2,1],"data_offsets":[8,16]},
        "transformer.transformer_blocks.0.attn.to_v.lora_A.weight":{"dtype":"F32","shape":[1,2],"data_offsets":[16,24]},
        "transformer.transformer_blocks.0.attn.to_v.lora_B.weight":{"dtype":"F32","shape":[2,1],"data_offsets":[24,32]},
        "transformer.transformer_blocks.0.attn.to_q.alpha":{"dtype":"F32","shape":[],"data_offsets":[32,36]}
    })", {1, 0, 2, 4, 0, 1, 6, 8, 2});
    flux::Graph g(false);
    flux::Adapter adapter(file.path.string(), 0.5f, g, []{});
    auto w = ggml_set_name(g.input(GGML_TYPE_F32, 2, 6), "double_blocks.0.img_attn.qkv.weight");
    auto x = g.input(GGML_TYPE_F32, 2, 2);
    auto ctx = g.get_ctx();
    g.prepare(adapter.apply(ctx, w, x, ggml_mul_mat(ctx, w, x)));
    adapter.validate();
    const float input[] = {1, 2, 3, 4};
    ggml_backend_tensor_set(x, input, 0, sizeof(input));
    ggml_backend_tensor_memset(w, 0, 0, ggml_nbytes(w));
    g.run();
    require(g.read_output() == std::vector<float>({2, 4, 0, 0, 6, 8, 6, 12, 0, 0, 12, 16}),
            "LoRA must apply Q alpha only to Q and leave unrelated K rows untouched");
}

/** Dense Klein LoKr uses the adapter multiplier alone, even with a large alpha. */
void test_flux_lokr() {
    AdapterFile file(R"({
        "diffusion_model.single_blocks.0.linear1.alpha":{"dtype":"BF16","shape":[],"data_offsets":[0,2]},
        "diffusion_model.single_blocks.0.linear1.lokr_w1":{"dtype":"BF16","shape":[2,2],"data_offsets":[2,10]},
        "diffusion_model.single_blocks.0.linear1.lokr_w2":{"dtype":"BF16","shape":[3,2],"data_offsets":[10,22]}
    })", {1e10f, 1, 2, -1, 3, 2, 1, 0, -1, 1, 3}, GGML_TYPE_BF16);
    flux::Graph g(false);
    flux::Adapter adapter(file.path.string(), 0.5f, g, []{});
    auto ctx = g.get_ctx();
    auto w = ggml_set_name(g.input(GGML_TYPE_F32, 4, 6), "model.diffusion_model.single_blocks.0.linear1.weight");
    auto x = g.input(GGML_TYPE_F32, 4, 2);
    g.prepare(adapter.apply(ctx, w, x, ggml_mul_mat(ctx, w, x)));
    adapter.validate();
    const float input[] = {1, 2, 3, 4, 4, -2, 1, 0};
    const std::vector<float> base(24, 1.f);
    ggml_backend_tensor_set(x, input, 0, sizeof(input));
    ggml_backend_tensor_set(w, base.data(), 0, ggml_nbytes(w));
    g.run();
    require(g.read_output() == std::vector<float>({22, 5, 28.5f, 23, 5, 29, 8, 4, 3, 3, 2, 5.5f}),
            "LoKr must compute (base + weight * kron(W1, W2)) for each token");
}

void test_flux_lokr_validation() {
    flux::Graph g(false);
    AdapterFile missing(R"({
        "diffusion_model.img_in.lokr_w1":{"dtype":"F32","shape":[1,1],"data_offsets":[0,4]}
    })", {1});
    require_throws<std::invalid_argument>([&] {
        flux::Adapter adapter(missing.path.string(), 1, g, []{});
    }, "LoKr requires both factors");
    AdapterFile decomposed(R"({
        "diffusion_model.img_in.lokr_w2_a":{"dtype":"F32","shape":[1,1],"data_offsets":[0,4]}
    })", {1});
    try {
        flux::Adapter adapter(decomposed.path.string(), 1, g, []{});
        throw std::runtime_error("Decomposed LoKr factors must be rejected");
    } catch (const std::invalid_argument & error) {
        require(std::string(error.what()).find("img_in.lokr_w2_a") != std::string::npos,
                "Unsupported LoKr diagnostics must identify the offending factor");
    }
    AdapterFile mismatch(R"({
        "diffusion_model.img_in.lokr_w1":{"dtype":"F32","shape":[2,1],"data_offsets":[0,8]},
        "diffusion_model.img_in.lokr_w2":{"dtype":"F32","shape":[2,2],"data_offsets":[8,24]}
    })", {1, 1, 1, 1, 1, 1});
    flux::Adapter adapter(mismatch.path.string(), 1, g, []{});
    auto w = ggml_set_name(g.input(GGML_TYPE_F32, 2, 2), "img_in.weight");
    auto x = g.input(GGML_TYPE_F32, 2);
    require_throws<std::invalid_argument>([&] {
        adapter.apply(g.get_ctx(), w, x, ggml_mul_mat(g.get_ctx(), w, x));
    }, "LoKr factor dimensions must multiply to the target shape");
}

/** FLUX.1 uses separate modulation projections for the single, image and text streams. */
void test_flux_modulation_adapter() {
    AdapterFile file(R"({
        "transformer.single_transformer_blocks.0.norm.linear.lora_A.weight":{"dtype":"F32","shape":[1,1],"data_offsets":[0,4]},
        "transformer.single_transformer_blocks.0.norm.linear.lora_B.weight":{"dtype":"F32","shape":[3,1],"data_offsets":[4,16]},
        "lora_unet_transformer_blocks_12_norm1_linear.lora_down.weight":{"dtype":"F32","shape":[1,1],"data_offsets":[16,20]},
        "lora_unet_transformer_blocks_12_norm1_linear.lora_up.weight":{"dtype":"F32","shape":[6,1],"data_offsets":[20,44]},
        "lora_unet_transformer_blocks_12_norm1_context_linear.lora_down.weight":{"dtype":"F32","shape":[1,1],"data_offsets":[44,48]},
        "lora_unet_transformer_blocks_12_norm1_context_linear.lora_up.weight":{"dtype":"F32","shape":[6,1],"data_offsets":[48,72]}
    })", {1, 1, 2, 3, 1, 4, 5, 6, 7, 8, 9, 1, 10, 11, 12, 13, 14, 15});
    flux::Graph g(false);
    flux::Adapter adapter(file.path.string(), 0.5f, g, []{});
    auto ctx = g.get_ctx();
    auto x = g.input(GGML_TYPE_F32, 1);
    std::vector<ggml_tensor *> weights;
    auto project = [&](const char * name, int rows) {
        auto w = ggml_set_name(g.input(GGML_TYPE_F32, 1, rows), name);
        weights.push_back(w);
        return adapter.apply(ctx, w, x, ggml_mul_mat(ctx, w, x));
    };
    auto single = project("single_blocks.0.modulation.lin.weight", 3);
    auto image = project("double_blocks.12.img_mod.lin.weight", 6);
    auto text = project("double_blocks.12.txt_mod.lin.weight", 6);
    adapter.validate();
    g.prepare(ggml_concat(ctx, single, ggml_concat(ctx, image, text, 0), 0));
    const float input = 2;
    ggml_backend_tensor_set(x, &input, 0, sizeof(input));
    for (auto w : weights) ggml_backend_tensor_memset(w, 0, 0, ggml_nbytes(w));
    g.run();
    require(g.read_output() == std::vector<float>({1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}),
            "LoRA must update the correct modulation stream and preserve row order");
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
    run_test("FLUX.3 Klein", [] { test_flux_graph(false); });
    run_test("FLUX.3 Klein Base", [] { test_flux_graph(true); });
    run_test("diffusion graph bounds", [] {
        require_throws<std::invalid_argument>([] { llama_diffusion_context graph(false, 100); },
                "too few graph nodes must be rejected before ggml allocation");
        require_throws<std::invalid_argument>([] { llama_diffusion_context graph(false, 1000000); },
                "graph metadata allocation must be bounded");
    });
    run_test("diffusion backend recovery", [] {
        int attempts = 0;
        bool accelerated = false;
        auto cpu = flux::preferred_backend(flux::Graph::default_capacity, [] {}, [&](flux::Graph & g) {
            ++attempts;
            if (g.gpu) {
                accelerated = true;
                throw llama_diffusion_backend_error("simulated backend failure");
            }
            return g.cpu != nullptr;
        });
        require(cpu && attempts == (accelerated ? 2 : 1), "expected a single CPU fallback");
        attempts = 0;
        require_throws<std::invalid_argument>([&] {
            flux::preferred_backend(flux::Graph::default_capacity, [] {}, [&](flux::Graph &) -> bool {
                ++attempts;
                throw std::invalid_argument("invalid input");
            });
        }, "validation errors must propagate");
        require(attempts == 1, "invalid requests should not be retried");
    });
    run_test("FLUX split LoRA", test_flux_adapter);
    run_test("FLUX dense BF16 LoKr", test_flux_lokr);
    run_test("FLUX LoKr validation", test_flux_lokr_validation);
    run_test("FLUX.1 modulation LoRA", test_flux_modulation_adapter);
    run_test("FLUX reference positions", test_reference_positions);
    run_test("FLUX.1 dev single reference", [] { test_joint_graph(1, 3072, 57, 4096, true, 1); });
    run_test("FLUX.2 Klein 9B single reference", [] { test_joint_graph(2, 4096, 32, 12288, false, 1); });
    run_test("FLUX.2 dev ten references", [] { test_joint_graph(2, 6144, 56, 15360, true, 10); });
    run_test("FLUX.2 Klein 4B four references", [] { test_joint_graph(2, 3072, 25, 7680, false, 4); });
    run_test("FLUX.2 Klein 9B four references", [] { test_joint_graph(2, 4096, 32, 12288, false, 4); });
    run_test("FLUX.1 dev", [] { test_joint_graph(1, 3072, 57, 4096, true); });
    run_test("FLUX.2 dev", [] { test_joint_graph(2, 6144, 56, 15360, true); });
    run_test("FLUX.2 Klein 4B", [] { test_joint_graph(2, 3072, 25, 7680, false); });
    run_test("FLUX.2 Klein 9B", [] { test_joint_graph(2, 4096, 32, 12288, false); });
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

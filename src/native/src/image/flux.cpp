#include "flux.hpp"
#include "llama-flux.h"

#include "adapter.hpp"
#include <random>
#include <filesystem>

namespace flux {
using namespace llama_flux;
namespace {
constexpr char architecture_key[] = "general.architecture";
constexpr char qwen_arch[] = "qwen3vl";
constexpr char klein_arch[] = "qwen3";
constexpr char qwen_padding[] = "<|endoftext|>";
constexpr char no_thinking[] = "<think>\n\n</think>\n\n";
constexpr char flux_arch[] = "flux";
constexpr char embedding_pattern[] = R"(^token_embd\.weight$)";
constexpr char user_prefix[] = "<|im_start|>user\n";
constexpr char assistant_suffix[] = "<|im_end|>\n<|im_start|>assistant\n";
constexpr int token_multiple = 80;
constexpr int max_steps = 100;
constexpr int fixed_tokens = 512;
constexpr char mistral_arch[] = "mistral3";
constexpr char t5_arch[] = "t5encoder";
constexpr char llama_arch[] = "llama";
constexpr char t5_full_arch[] = "t5";
constexpr char mistral_prefix[] = "[SYSTEM_PROMPT]You reason about image descriptions. Focus on object relationships, "
        "attributes and actions without speculation.[/SYSTEM_PROMPT][INST]";
constexpr char mistral_suffix[] = "[/INST]";
constexpr int half_time_dim = time_dim / 2;
constexpr float time_scale = 1000.0f;
constexpr float time_base = 10000.0f;
} // namespace

// Encoders only consume intermediate hidden states. Exclude unused blocks
// and the output head when planning their GPU weight budget.
static int fit_text_layers(const std::string & path, ggml_backend_dev_t device, int depth) {
    if (!device) return 0;
    size_t available, total;
    ggml_backend_dev_memory(device, &available, &total);
    const size_t reserve = (depth == mistral_depth ? 768ULL : 1536ULL) << 20;
    if (!available) return -1;
    if (available <= reserve) return 0;
    available -= reserve;
    if (std::filesystem::file_size(std::filesystem::u8path(path)) <= available) return -1;
    gguf_context_ptr meta(gguf_init_from_file(path.c_str(), {true, nullptr}));
    if (!meta) throw std::invalid_argument("Invalid text encoder GGUF");
    std::map<int, size_t, std::greater<int>> blocks;
    for (int64_t i = 0; i < gguf_get_n_tensors(meta.get()); ++i) {
        const char * name = gguf_get_tensor_name(meta.get(), i);
        const auto bytes = gguf_get_tensor_size(meta.get(), i);
        if (!depth && std::strcmp(name, "output.weight") == 0) {
            if (bytes >= available) return 0;
            available -= bytes;
        }
        int layer;
        if (std::sscanf(name, "blk.%d", &layer) == 1 || std::sscanf(name, "enc.blk.%d", &layer) == 1) {
            if (!depth || layer < depth) blocks[layer] += bytes;
        }
    }
    int count = 0;
    for (const auto & block : blocks) {
        if (block.second > available) break;
        available -= block.second;
        ++count;
    }
    return depth || !count ? count : count + 1;
}

int auto_layers(const std::string & path, ggml_backend_dev_t device) {
    return fit_text_layers(path, device, 0);
}

// Check the GGUF metadata before uploading an incompatible encoder or running the VAE.
static void validate_klein_encoder(const std::string & path, int features) {
    gguf_context_ptr meta(gguf_init_from_file(path.c_str(), {true, nullptr}));
    if (!meta) throw std::invalid_argument("Invalid FLUX.2 Klein encoder GGUF");
    const auto key = gguf_find_key(meta.get(), architecture_key);
    if (key < 0 || gguf_get_kv_type(meta.get(), key) != GGUF_TYPE_STRING) {
        throw std::invalid_argument("Missing architecture in FLUX.2 Klein encoder GGUF");
    }
    const std::string actual = gguf_get_val_str(meta.get(), key);
    if (actual != klein_arch) {
        const char * required = features == klein_9b_features ? "Qwen3-8B" : "Qwen3-4B";
        throw std::invalid_argument(std::string("FLUX.2 Klein requires ") + required +
                " (GGUF architecture " + klein_arch + "), got " + actual);
    }
}

static auto load(const std::string & path, int gpu_layers, Graph & graph, const std::string & arch) {
    auto params = llama_model_default_params();
    params.devices = graph.devices;
    const int depth = arch == mistral_arch ? mistral_depth :
            arch == klein_arch ? klein_depth : arch == qwen_arch ? encoder_depth : 0;
    params.n_gpu_layers = graph.gpu ? gpu_layers : 0;
    if (params.n_gpu_layers < 0 && arch != flux_arch) {
        params.n_gpu_layers = fit_text_layers(path, graph.devices[0], depth);
    }
    // CPU-specific repacking makes host matrices unavailable for GPU staging.
    params.use_extra_bufts = !graph.gpu;
    params.no_host = true;
    // The last ten Mistral blocks and the LM head never run during FLUX.2
    // conditioning. Spend the offload budget on blocks that actually execute.
    if (depth && params.n_gpu_layers) {
        const int count = params.n_gpu_layers < 0 ? depth : std::min(depth, params.n_gpu_layers);
        graph.active_blocks = R"(^blk\.()";
        for (int i = depth-count; i < depth; ++i) {
            if (i > depth-count) graph.active_blocks += "|";
            graph.active_blocks += std::to_string(i);
        }
        graph.active_blocks += R"()\.)";
        const auto buft = ggml_backend_get_default_buffer_type(graph.gpu.get());
        graph.overrides[0] = {graph.active_blocks.c_str(), buft};
        if (params.n_gpu_layers < 0) graph.overrides[1] = {embedding_pattern, buft};
        params.tensor_buft_overrides = graph.overrides;
        params.n_gpu_layers = 0;
    }
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
            llama_model_load_from_file(path.c_str(), params), llama_model_free);
    char name[64] = {};
    if (!model) throw std::runtime_error("Failed to load " + arch + " weights for image generation");
    if (llama_model_meta_val_str(model.get(), architecture_key, name, sizeof(name)) < 0) {
        throw std::invalid_argument("Missing architecture for image model " + arch);
    }
    if (name != arch && !(arch == mistral_arch && std::strcmp(name, llama_arch) == 0) &&
            !(arch == t5_arch && std::strcmp(name, t5_full_arch) == 0)) {
        throw std::invalid_argument("Expected GGUF architecture " + arch + " for image generation, got " + name);
    }
    return model;
}

static std::vector<float> encode_t5(const std::string & path, const std::string & prompt, int gpu_layers,
        const std::string & tokenizer, size_t capacity, const InferenceCheckpoint & checkpoint) {
    Graph g(gpu_layers != 0, capacity);
    auto model = tokenizer.empty() ? load(path, gpu_layers, g, t5_arch)
            : load_t5_safetensors(path, tokenizer, gpu_layers, g, checkpoint);
    auto vocab = llama_model_get_vocab(model.get());
    if (llama_model_n_embd_out(model.get()) != t5_dim || llama_vocab_eos(vocab) < 0 || llama_vocab_pad(vocab) < 0) {
        throw std::invalid_argument("FLUX.1 requires a T5-XXL encoder");
    }
    std::vector<llama_token> tokens(fixed_tokens, llama_vocab_pad(vocab));
    const int n = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), fixed_tokens-1, false, false);
    if (n <= 0) throw std::invalid_argument("FLUX.1 prompt exceeds the T5 context");
    tokens[n] = llama_vocab_eos(vocab);
    auto params = llama_context_default_params();
    params.n_ctx = params.n_batch = params.n_ubatch = fixed_tokens;
    params.embeddings = true;
    params.pooling_type = LLAMA_POOLING_TYPE_NONE;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(model.get(), params), llama_free);
    checkpoint();
    auto batch = llama_batch_get_one(tokens.data(), fixed_tokens);
    std::vector<int8_t> all_tokens(fixed_tokens, 1);
    batch.logits = all_tokens.data();
    if (!ctx || llama_encode(ctx.get(), batch)) {
        throw std::runtime_error("T5-XXL encoding failed");
    }
    auto data = llama_get_embeddings(ctx.get());
    if (!data) throw std::runtime_error("T5-XXL returned no embeddings");
    if (!std::all_of(data, data + fixed_tokens * t5_dim, [](float v) { return std::isfinite(v); })) {
        throw std::runtime_error("T5-XXL returned non-finite embeddings");
    }
    return {data, data + fixed_tokens * t5_dim};
}

static std::vector<float> encode_prompt(Graph & g, const llama_model * model, const std::string & prompt,
        const llama_flux_info & info, int token_limit, bool offload, const InferenceCheckpoint & checkpoint) {
    const bool klein = info.version == 2 && !info.embedded_guidance;
    const bool mistral = info.version == 2 && info.embedded_guidance;
    if (info.version == 2) token_limit = fixed_tokens;
    const auto * vocab = llama_model_get_vocab(model);
    if (llama_vocab_type(vocab) == LLAMA_VOCAB_TYPE_NONE) {
        throw std::invalid_argument("Image text encoder requires a tokenizer");
    }
    const std::string chat = mistral ? mistral_prefix + prompt + mistral_suffix :
            user_prefix + prompt + assistant_suffix + (klein ? no_thinking : "");
    std::vector<llama_token> tokens(token_limit);
    const int real = llama_tokenize(vocab, chat.data(), chat.size(), tokens.data(), token_limit, mistral, true);
    if (real <= 0) {
        throw std::invalid_argument("FLUX prompt exceeds the encoder context of " + std::to_string(token_limit) + " tokens");
    }
    const int count = info.version == 2 ? fixed_tokens : std::min(max_tokens, (real + token_multiple - 1) / token_multiple * token_multiple);
    auto pad = llama_vocab_pad(vocab);
    if (klein && pad == LLAMA_TOKEN_NULL &&
            llama_tokenize(vocab, qwen_padding, sizeof(qwen_padding)-1, &pad, 1, false, true) != 1) {
        throw std::invalid_argument("Qwen3 padding token is missing");
    }
    if (pad == LLAMA_TOKEN_NULL) throw std::invalid_argument("Encoder padding token is missing");
    tokens.resize(real);
    tokens.resize(count, pad);
    std::vector<int32_t> pos(count, 1);
    std::vector<ggml_fp16_t> mask(count * count, ggml_fp32_to_fp16(-INFINITY));
    // Padded queries still contribute to FLUX. They attend only to real keys.
    for (int i = 0; i < count; ++i) {
        if (info.version == 2 || i < real) pos[i] = i;
        std::fill_n(mask.data() + i * count, std::min(real, i + 1), ggml_fp32_to_fp16(0));
    }
    auto ids = g.input(GGML_TYPE_I32, count);
    auto positions = g.input(GGML_TYPE_I32, count);
    auto causal = g.input(GGML_TYPE_F16, count, count);
    g.prepare(llama_flux_encode(model, g, ids, positions, causal), offload);
    ggml_backend_tensor_set(ids, tokens.data(), 0, ggml_nbytes(ids));
    ggml_backend_tensor_set(positions, pos.data(), 0, ggml_nbytes(positions));
    ggml_backend_tensor_set(causal, mask.data(), 0, ggml_nbytes(causal));
    checkpoint();
    g.run();
    return g.read_output();
}

struct Conditioning {
    std::vector<float> positive;
    std::vector<float> negative;
};

static Conditioning encode(const std::string & path, const std::string & prompt, const Settings & settings,
        int gpu_layers, const llama_flux_info & info, const InferenceCheckpoint & checkpoint) {
    if (info.version == 1) {
        return {encode_t5(path, prompt, gpu_layers, settings.t5_tokenizer, settings.capacity, checkpoint), {}};
    }
    Graph g(gpu_layers != 0, settings.capacity);
    const bool klein = info.version == 2 && !info.embedded_guidance;
    const bool mistral = info.version == 2 && info.embedded_guidance;
    auto model = load(path, gpu_layers, g, mistral ? mistral_arch : klein ? klein_arch : qwen_arch);
    if (klein && llama_model_n_embd(model.get()) * (klein_depth / klein_stride) != info.text_dim) {
        throw std::invalid_argument(info.text_dim == klein_9b_features ?
                "FLUX.2 Klein 9B requires Qwen3-8B" : "FLUX.2 Klein 4B requires Qwen3-4B");
    }
    auto run = [&](const std::string & text) {
        return encode_prompt(g, model.get(), text, info, settings.token_limit, gpu_layers < 0, checkpoint);
    };
    Conditioning result{run(prompt), {}};
    if (!info.embedded_guidance && settings.guidance != 1.f) {
        g.reset();
        result.negative = run(settings.negative_prompt);
    }
    return result;
}

std::vector<int32_t> position_ids(const Settings & settings, int ref_count, int tokens) {
    const int w = settings.width / patch_size, h = settings.height / patch_size;
    const int patches = w * h + ref_count;
    const int length = patches + tokens;
    const int axes = position_axes(settings.version, ref_count != 0);
    std::vector<int32_t> ids(length * axes);
    auto * row = ids.data() + (has_reference_axis(settings.version, ref_count != 0) ? length : 0);
    auto * column = row + length;
    auto * sequence = column + length;
    int offset = 0;
    auto grid = [&](int width, int height, int index) {
        if (width * height > patches - offset) throw std::invalid_argument("Too many FLUX reference patches");
        for (int i = 0; i < width*height; ++i, ++offset) {
            row[offset] = i / width;
            column[offset] = i % width;
            if (settings.version == 1 && index) ids[offset] = index;
            if (settings.version == 2 && index) ids[offset] = index * reference_time_stride;
            if (settings.version == 3) sequence[offset] = -index;
        }
    };
    grid(w, h, 0);
    if (ref_count) {
        int index = 0;
        for (const auto & ref : settings.references) grid(ref.width / patch_size, ref.height / patch_size, ++index);
    }
    if (offset != patches) throw std::invalid_argument("Missing FLUX reference patches");
    if (settings.version != 1) {
        for (int i = 0; i < tokens; ++i) sequence[offset + i] = i;
    }
    return ids;
}

static std::vector<float> sample(const std::string & path, const std::vector<float> & encoded,
        const std::vector<float> & negative, const std::vector<float> & pooled, const std::vector<float> & refs,
        const Settings & settings, const llama_flux_info & info, int gpu_layers, const InferenceCheckpoint & checkpoint) {
    const int w = settings.width / patch_size, h = settings.height / patch_size;
    Graph g(gpu_layers != 0, settings.capacity);
    std::unique_ptr<Adapter> adapter;
    if (!settings.adapter.empty() && settings.adapter_weight != 0) {
        adapter = std::make_unique<Adapter>(settings.adapter, settings.adapter_weight, g, checkpoint, path);
    }
    // A checkpoint is applied once at load time. Only low-rank updates
    // participate in the planning and inference graphs.
    auto * blend = adapter ? adapter->blend.get() : nullptr;
    auto * projections = blend ? nullptr : adapter.get();
    const bool direct = blend && blend->direct();
    const auto & weights = direct ? settings.adapter : path;
    const int patches = w * h;
    const int channels = settings.version == 1 ? dev1_latent_dim : latent_dim;
    const int features = info.text_dim;
    // Two predictions in one graph keep every staged CPU weight on the GPU
    // until its second use. Equal-length prompts can share one prediction graph.
    const bool reuse = g.gpu && !negative.empty() && negative.size() == encoded.size();
    const bool img2img = settings.image_to_image;
    const int ref_count = img2img ? 0 : refs.size() / channels;
    if (img2img && refs.size() != size_t(patches * channels)) throw std::invalid_argument("Incorrect initial latent size");
    if (g.gpu && gpu_layers < 0) {
        gpu_layers = llama_flux_fit_layers(weights.c_str(), g.devices[0], patches, encoded.size() / features,
                ref_count, reuse ? 0 : negative.size() / features, projections, settings.capacity);
        if (!gpu_layers) {
            adapter.reset();
            return sample(path, encoded, negative, pooled, refs, settings, info, 0, checkpoint);
        }
    }
    auto model = blend && !direct ? blend->load(g, gpu_layers, checkpoint) : load(weights, gpu_layers, g, flux_arch);
    if (llama_flux_version(model.get()) != settings.version) {
        throw std::invalid_argument("FLUX checkpoint does not match the selected model purpose");
    }
    auto image = g.input(GGML_TYPE_F32, channels, patches);
    auto times = g.input(GGML_TYPE_F32, time_dim, time_count);
    auto dt = g.input(GGML_TYPE_F32, 1);
    ggml_set_output(image);
    auto ctx = g.get_ctx();

    // Mark constants as outputs so their storage survives every scheduler run.
    std::vector<std::pair<ggml_tensor *, const void *>> uploads;
    auto constant = [&](ggml_type type, int x, int y, const void * data) {
        auto t = g.input(type, x, y);
        ggml_set_output(t);
        uploads.emplace_back(t, data);
        return t;
    };
    llama_flux_inputs extra;
    extra.adapter = projections;
    if (!pooled.empty()) extra.pooled = constant(GGML_TYPE_F32, clip_dim, 1, pooled.data());
    if (ref_count) extra.references = constant(GGML_TYPE_F32, channels, ref_count, refs.data());
    std::vector<std::vector<int32_t>> positions;
    ggml_tensor * shared_text = nullptr;
    ggml_tensor * saved_velocity = nullptr;
    auto predict = [&](const std::vector<float> & embedding) {
        const int tokens = embedding.size() / features;
        const int length = patches + ref_count + tokens;
        auto & ids = positions.emplace_back(position_ids(settings, ref_count, tokens));
        auto text = constant(GGML_TYPE_F32, features, tokens, embedding.data());
        if (reuse) shared_text = text;
        auto pos = constant(GGML_TYPE_I32, length, position_axes(settings.version, ref_count != 0), ids.data());
        return llama_flux_velocity(model.get(), g, image, text, times, pos, extra);
    };
    auto prediction = predict(encoded);
    auto velocity = prediction;
    if (!negative.empty()) {
        if (reuse) {
            // These inputs must also survive the first run of the scheduler.
            ggml_set_output(times);
            ggml_set_output(dt);
            ggml_set_output(prediction);
            saved_velocity = g.input(GGML_TYPE_F32, channels, patches);
            ggml_set_output(saved_velocity);
        }
        auto uncond = reuse ? saved_velocity : predict(negative);
        velocity = ggml_add(ctx, uncond, ggml_scale(ctx, ggml_sub(ctx, velocity, uncond), settings.guidance));
    }
    if (projections) projections->validate();
    g.prepare(ggml_add(ctx, image, ggml_mul(ctx, velocity, dt)), true);
    for (auto [t, data] : uploads) ggml_backend_tensor_set(t, data, 0, ggml_nbytes(t));
    if (reuse) ggml_backend_tensor_memset(saved_velocity, 0, 0, ggml_nbytes(saved_velocity));

    // A single initial image is noised. Reference-conditioned generation
    // starts from pure noise and keeps the conditioning patches unchanged.
    const float start = img2img ? settings.strength : 1.f;
    auto schedule = [&](int i) {
        const float t = float(settings.steps - i) / settings.steps;
        return start * settings.shift * t / ((1.0f - t) + settings.shift * t);
    };
    std::mt19937 rng(settings.seed);
    std::normal_distribution<float> noise;
    std::vector<float> state(patches * channels);
    for (size_t i = 0; i < state.size(); ++i) {
        state[i] = start * noise(rng);
        if (img2img) state[i] += (1.f - start) * refs[i];
    }
    ggml_backend_tensor_set(image, state.data(), 0, ggml_nbytes(image));

    if (settings.on_step) settings.on_step(0);
    for (int step = 0; step < settings.steps; ++step) {
        checkpoint();
        const float t = schedule(step), target = schedule(step + 1);
        std::array<float, time_dim * time_count> embedding;
        int index = 0;
        for (float time : {t, info.embedded_guidance ? settings.guidance : 0.f, target}) {
            for (int i = 0; i < half_time_dim; ++i) {
                const float angle = time_scale * time * std::pow(time_base, -float(i) / half_time_dim);
                embedding[index + i] = std::cos(angle);
                embedding[index + i + half_time_dim] = std::sin(angle);
            }
            index += time_dim;
        }
        ggml_backend_tensor_set(times, embedding.data(), 0, ggml_nbytes(times));
        const float delta = target - t;
        ggml_backend_tensor_set(dt, &delta, 0, sizeof(delta));
        if (reuse) {
            // Keep the same latent and time for both passes. Only the positive
            // pass's guided Euler result is copied back to the latent.
            ggml_backend_tensor_set(shared_text, negative.data(), 0, ggml_nbytes(shared_text));
            g.run();
            ggml_backend_tensor_copy(prediction, saved_velocity);
            checkpoint();
            ggml_backend_tensor_set(shared_text, encoded.data(), 0, ggml_nbytes(shared_text));
        }
        g.run();
        if (settings.on_step) settings.on_step(step + 1);
        if (step + 1 < settings.steps) ggml_backend_tensor_copy(g.output, image);
    }
    return g.read_output();
}

std::vector<int32_t> generate(const std::string & encoder, const std::string & model, const std::string & vae,
        const std::string & prompt, const Settings & settings, Offload offload,
        const InferenceCheckpoint & checkpoint) {
    const int width = settings.width, height = settings.height;
    if (prompt.empty() || prompt.size() > 65536 || width < 64 || height < 64 || width > 1024 || height > 1024 ||
            width % patch_size || height % patch_size || settings.steps < 1 || settings.steps > max_steps ||
            settings.version < 1 || settings.version > 3 || !std::isfinite(settings.adapter_weight) ||
            !std::isfinite(settings.guidance) || settings.guidance < 0 || settings.references.size() > max_references ||
            (settings.version == 1 && settings.references.size() > 1) || settings.negative_prompt.size() > 65536 ||
            !std::isfinite(settings.strength) || settings.strength <= 0 || settings.strength > 1 ||
            settings.capacity < Graph::default_capacity || settings.capacity > Graph::max_capacity ||
            !std::isfinite(settings.shift) || settings.shift <= 0 || settings.token_limit < 1 || settings.token_limit > max_tokens ||
            offload.encoder_layers < -1 || offload.model_layers < -1) {
        throw std::invalid_argument("Invalid FLUX prompt or image settings");
    }
    if (settings.image_to_image && (settings.version == 3 || settings.references.size() != 1)) {
        throw std::invalid_argument("Image-to-image requires FLUX.1 or FLUX.2 and exactly one initial image");
    }
    checkpoint();
    const auto info = llama_flux_inspect(model.c_str());
    if (info.version != settings.version) throw std::invalid_argument("Incorrect FLUX model family");
    if (info.version == 2 && !info.embedded_guidance) {
        if (settings.references.size() > klein_max_references) {
            throw std::invalid_argument("FLUX.2 Klein accepts up to four reference images");
        }
        validate_klein_encoder(encoder, info.text_dim);
    }
    if (!settings.negative_prompt.empty() && (info.embedded_guidance || info.flow_map || settings.guidance == 1.f)) {
        throw std::invalid_argument("Negative prompts require a base model with guidance other than 1");
    }
    auto run_stage = [&](auto stage) { return preferred_backend(settings.capacity, checkpoint, stage); };
    std::vector<float> refs, pooled;
    size_t remaining = settings.image_to_image ? initial_pixels : reference_pixels;
    for (const auto & ref : settings.references) {
        const bool valid_size = ref.pixels.size() <= remaining &&
                (!settings.image_to_image || (ref.width == width && ref.height == height));
        if (!valid_size || ref.width < patch_size || ref.height < patch_size || ref.width > 1024 || ref.height > 1024 ||
                ref.width % patch_size || ref.height % patch_size || ref.pixels.size() != size_t(ref.width*ref.height)) {
            throw std::invalid_argument("Invalid FLUX reference dimensions");
        }
        remaining -= ref.pixels.size();
        checkpoint();
        auto tokens = run_stage([&](Graph & g) { return encode_reference(g, vae, ref, settings.version, checkpoint); });
        refs.insert(refs.end(), tokens.begin(), tokens.end());
    }
    if (settings.version == 1) {
        pooled = run_stage([&](Graph & g) { return encode_clip(g, settings.clip, settings.clip_tokens, checkpoint); });
    }
    const auto text = encode(encoder, prompt, settings, offload.encoder_layers, info, checkpoint);
    checkpoint();
    const auto latents = sample(model, text.positive, text.negative, pooled, refs, settings, info,
            offload.model_layers, checkpoint);
    checkpoint();
    return run_stage([&](Graph & g) { return decode(g, vae, latents, width, height, settings.version, checkpoint); });
}

} // namespace flux

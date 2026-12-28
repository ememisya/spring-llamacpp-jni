#include "weights.hpp"
#include "vendor/nlohmann/json.hpp"
#include <filesystem>

namespace llama_jni {
void Weights::read(uint64_t start, void * dest, size_t size) {
    if (!file.seekg(start).read(static_cast<char *>(dest), size)) {
        throw std::runtime_error("Incomplete model file");
    }
}

Weights::Weights(const std::string & path)
        : file(std::filesystem::u8path(path), std::ios::binary | std::ios::ate) {
    if (!file) throw std::runtime_error("Cannot open weights");
    const uint64_t size = file.tellg();
    uint64_t length;
    read(0, &length, sizeof(length));
    if (std::memcmp(&length, "GGUF", 4) == 0) {
        ggml_context * raw = nullptr;
        gguf.reset(gguf_init_from_file(path.c_str(), {true, &raw}));
        ggml_context_ptr ctx(raw);
        if (!gguf) throw std::invalid_argument("Invalid GGUF");
        auto meta = gguf.get();
        for (int64_t i = 0; i < gguf_get_n_kv(meta); ++i) {
            if (gguf_get_kv_type(meta, i) == GGUF_TYPE_FLOAT32) {
                metadata.emplace(gguf_get_key(meta, i), gguf_get_val_f32(meta, i));
            }
        }
        for (int64_t i = 0; i < gguf_get_n_tensors(meta); ++i) {
            auto name = gguf_get_tensor_name(meta, i);
            auto t = ggml_get_tensor(raw, name);
            std::vector<int64_t> shape(t->ne, t->ne + ggml_n_dims(t));
            std::reverse(shape.begin(), shape.end());
            const auto start = gguf_get_data_offset(meta) + gguf_get_tensor_offset(meta, i);
            if (start > size || ggml_nbytes(t) > size-start) {
                throw std::invalid_argument("Invalid GGUF tensor");
            }
            entries[name] = {shape, start, ggml_nbytes(t), t->type};
        }
        return;
    }
    if (length > 16 * 1024 * 1024 || length + 8 > size) throw std::invalid_argument("Invalid safetensors header");
    std::string json(length, '\0');
    read(8, json.data(), length);
    const auto header = nlohmann::json::parse(json);
    for (const auto & [key, value] : header.items()) {
        if (key == "__metadata__") continue;
        const auto & offsets = value.at("data_offsets");
        const auto begin = offsets.at(0).get<uint64_t>(), end = offsets.at(1).get<uint64_t>();
        if (begin > end || end > size-length-8) throw std::invalid_argument("Invalid tensor bounds for " + key);
        const auto & type = value.at("dtype");
        entries[key] = {value.at("shape").get<std::vector<int64_t>>(), length + 8 + begin, end-begin,
                type == "F32" ? GGML_TYPE_F32 : type == "F16" ? GGML_TYPE_F16 :
                type == "BF16" ? GGML_TYPE_BF16 : GGML_TYPE_COUNT, type == "F8_E4M3" || type == "F8_E4M3FN"};
    }
}

// E4M3FN has bias 7, subnormals and a finite exponent-15 range. All its
// finite values have an exact representation in bfloat16.
static const auto fp8 = [] {
    std::array<float, 256> table;
    for (int i = 0; i < 256; ++i) {
        int exp = (i >> 3) & 15, fraction = i & 7;
        float magnitude = std::ldexp(float(fraction + (exp ? 8 : 0)), std::max(1, exp) - 10);
        table[i] = (i & 127) == 127 ? NAN : (i & 128 ? -magnitude : magnitude);
    }
    return table;
}();

void Weights::load_matrix(const std::string & key, ggml_tensor * dest) {
    const auto & e = entries.at(key);
    const size_t n = ggml_nelements(dest);
    if (dest->type != GGML_TYPE_BF16 || e.shape != std::vector<int64_t>{dest->ne[1], dest->ne[0]}) {
        throw std::invalid_argument("Invalid BF16 matrix " + key);
    }
    if (e.fp8 && e.size == n) {
        static const auto half = [] {
            std::array<ggml_bf16_t, 256> result;
            ggml_fp32_to_bf16_row(fp8.data(), result.data(), result.size());
            return result;
        }();
        std::vector<uint8_t> packed(std::min<size_t>(n, 4 << 20));
        std::vector<ggml_bf16_t> values(packed.size());
        for (size_t offset = 0; offset < n; offset += packed.size()) {
            size_t count = std::min(n-offset, packed.size());
            read(e.start + offset, packed.data(), count);
            const auto * lut = half.data();
            const auto * src = packed.data();
            auto * dst = values.data();
            for (size_t i = 0; i < count; ++i) dst[i] = lut[src[i]];
            ggml_backend_tensor_set(dest, values.data(), offset * sizeof(ggml_bf16_t), count * sizeof(ggml_bf16_t));
        }
        return;
    }
    std::vector<float> values(n);
    load(key, e.shape, values);
    std::vector<ggml_bf16_t> converted(n);
    ggml_fp32_to_bf16_row(values.data(), converted.data(), n);
    ggml_backend_tensor_set(dest, converted.data(), 0, ggml_nbytes(dest));
}

void Weights::load(const std::string & key, const std::vector<int64_t> & shape, std::vector<float> & values) {
    auto it = entries.find(key);
    if (it == entries.end()) throw std::invalid_argument("Missing tensor " + key);
    const auto & e = it->second;
    if (e.shape != shape || !e.has_elements(values.size())) throw std::invalid_argument("Invalid tensor " + key);
    std::vector<uint8_t> packed;
    read_floats(e, 0, values.data(), values.size(), packed);
}

void Weights::read_floats(const Entry & e, size_t offset, float * dest, size_t count,
        std::vector<uint8_t> & packed) {
    if (e.fp8) {
        packed.resize(count);
        read(e.start + offset, packed.data(), count);
        const auto * lut = fp8.data();
        const auto * src = packed.data();
        for (size_t i = 0; i < count; ++i) dest[i] = lut[src[i]];
        return;
    }
    const auto start = e.start + ggml_row_size(e.type, offset);
    const auto bytes = ggml_row_size(e.type, count);
    if (e.type == GGML_TYPE_F32) return read(start, dest, bytes);
    const auto convert = ggml_get_type_traits(e.type)->to_float;
    if (!convert) throw std::invalid_argument("Unsupported weight type " + std::string(ggml_type_name(e.type)));
    packed.resize(bytes);
    read(start, packed.data(), bytes);
    convert(packed.data(), dest, count);
}

// Stream complete rows so the two input files and the destination can use
// different block sizes. Only the resulting transformer is resident.
void Weights::blend(ggml_tensor * dest, Weights & other, const std::string & key, float scale,
        const InferenceCheckpoint & checkpoint) {
    const auto & base = entries.at(dest->name);
    const auto & overlay = other.entries.at(key);
    const size_t width = dest->ne[0], total = ggml_nelements(dest);
    if (!width || base.type != dest->type || base.shape != overlay.shape ||
            !base.has_elements(total) || !overlay.has_elements(total) ||
            (!overlay.fp8 && width % ggml_blck_size(overlay.type) != 0)) {
        throw std::invalid_argument("Invalid checkpoint tensor " + key);
    }
    auto encode = ggml_get_type_traits_cpu(dest->type)->from_float;
    if (!encode) encode = ggml_get_type_traits(dest->type)->from_float_ref;
    const bool copy = scale == 1.f && overlay.type == dest->type;
    if (!copy && dest->type != GGML_TYPE_F32 && !encode) {
        throw std::invalid_argument("Cannot blend checkpoint into " + std::string(ggml_type_name(dest->type)) + " weights");
    }
    if (!copy && ggml_is_quantized(dest->type)) ggml_quantize_init(dest->type);
    const size_t chunk = std::min(total, std::max<size_t>(1, (1 << 20) / width) * width);
    std::vector<uint8_t> packed;
    std::vector<float> values(copy ? 0 : chunk), original(scale == 1.f ? 0 : chunk);
    for (size_t offset = 0; offset < total; offset += chunk) {
        checkpoint();
        const size_t count = std::min(chunk, total - offset);
        const auto start = ggml_row_size(dest->type, offset);
        const auto bytes = ggml_row_size(dest->type, count);
        if (copy) {
            packed.resize(bytes);
            other.read(overlay.start + start, packed.data(), bytes);
        } else {
            auto * y = values.data();
            other.read_floats(overlay, offset, y, count, packed);
            if (scale != 1.f) {
                auto * x = original.data();
                read_floats(base, offset, x, count, packed);
                for (size_t i = 0; i < count; ++i) y[i] = x[i] + scale * (y[i] - x[i]);
            }
            if (!ggml_validate_row_data(GGML_TYPE_F32, y, count * sizeof(float))) {
                throw std::invalid_argument("Non-finite checkpoint blend for " + key);
            }
            if (dest->type == GGML_TYPE_F32) {
                ggml_backend_tensor_set(dest, y, start, bytes);
                continue;
            }
            packed.resize(bytes);
            encode(y, packed.data(), count);
        }
        ggml_backend_tensor_set(dest, packed.data(), start, bytes);
    }
}

ggml_backend_buffer_ptr Weights::upload(ggml_context * weights, ggml_backend_t backend,
        const InferenceCheckpoint & checkpoint) {
    ggml_backend_buffer_ptr buffer(ggml_backend_alloc_ctx_tensors(weights, backend));
    if (!buffer) throw std::bad_alloc();
    ggml_backend_buffer_set_usage(buffer.get(), GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
    std::vector<uint8_t> packed;
    for (auto w = ggml_get_first_tensor(weights); w; w = ggml_get_next_tensor(weights, w)) {
        checkpoint();
        const auto & entry = entries.at(w->name);
        const auto & shape = entry.shape;
        if (shape.size() > GGML_MAX_DIMS) throw std::invalid_argument("Invalid weight rank");
        for (size_t i = 0; i < GGML_MAX_DIMS; ++i) {
            if (w->ne[i] != (i < shape.size() ? shape[shape.size()-1-i] : 1)) {
                throw std::invalid_argument("Incorrect shape for " + std::string(w->name));
            }
        }
        // Stream matching weights without an intermediate float copy.
        if (entry.type == w->type) {
            if (entry.size != ggml_nbytes(w)) throw std::invalid_argument("Invalid byte count for " + std::string(w->name));
            packed.resize(std::min<size_t>(entry.size, 8 << 20));
            for (size_t offset = 0; offset < entry.size; offset += packed.size()) {
                const size_t count = std::min<size_t>(packed.size(), entry.size - offset);
                read(entry.start + offset, packed.data(), count);
                ggml_backend_tensor_set(w, packed.data(), offset, count);
            }
            continue;
        }
        if (w->type != GGML_TYPE_F32) throw std::invalid_argument("Unsupported weight conversion for " + std::string(w->name));
        std::vector<float> values(ggml_nelements(w));
        load(w->name, shape, values);
        ggml_backend_tensor_set(w, values.data(), 0, ggml_nbytes(w));
    }
    return buffer;
}

} // namespace llama_jni

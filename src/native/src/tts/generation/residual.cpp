#include "residual.hpp"
#include "tts/codec/waveform.hpp"
#include "llama-ext.h"
#include <numeric>
#include <random>

namespace llama_jni {
namespace {

using namespace tts;
constexpr int vocabulary = 2048;

// The last slot optionally represents the backbone's end-of-speech token.
// Padding, language and other control tokens are never audio codes.
int sample_code(const float * logits, std::mt19937 & rng, const float * stop = nullptr) {
    std::array<int, vocabulary + 1> ids;
    std::iota(ids.begin(), ids.end(), 0);
    auto score = [&](int i) { return i == vocabulary ? *stop : logits[i]; };
    constexpr int top = 50;
    std::partial_sort(ids.begin(), ids.begin() + top, ids.begin() + vocabulary + (stop != nullptr),
            [&](int a, int b) { return score(a) > score(b); });
    std::array<float, top> weights;
    for (int i = 0; i < top; ++i) weights[i] = std::exp((score(ids[i]) - score(ids[0])) / 0.9f);
    return ids[std::discrete_distribution<int>(weights.begin(), weights.end())(rng)];
}

class CodePredictor : private AudioTransformer {
    Tensor state, head, logits, semantic, acoustic;

    Tensor remember(Tensor rows) override {
        return ggml_set_rows(ctx, cache(rows->ne[0], 16), rows, positions);
    }

    // Read only the selected row from the packed embedding tables.
    static void embedding(Tensor table, int index, float * result) {
        const size_t size = table->nb[1];
        if (table->type == GGML_TYPE_F32) {
            ggml_backend_tensor_get(table, result, index * size, size);
        } else {
            std::vector<uint8_t> bytes(size);
            ggml_backend_tensor_get(table, bytes.data(), index * size, size);
            ggml_get_type_traits(table->type)->to_float(bytes.data(), result, table->ne[0]);
        }
    }

public:
    explicit CodePredictor(AudioProjector & audio) : AudioTransformer(audio) {
        const std::string p = "a.gen.code.";
        semantic = weight(p + "out_embd.weight", audio.weights.width, 3072);
        acoustic = weight(p + "embd.weight", audio.weights.width, vocabulary, 15);
        state = input(audio.weights.width);
        head = input(1, 1, GGML_TYPE_I32);
        positions = input(1, 1, GGML_TYPE_I32);
        mask = input(16);
        auto h = transform(linear(state, p + "proj_in", 1024), p, true);
        logits = ggml_mul_mat_id(ctx, weight(p + "head.weight", 1024, vocabulary, 15), h, head);
        output(logits);
        prepare();
    }

    // A frame starts with the talker's hidden state. Each subsequent input
    // is one code embedding. Their sum conditions the next backbone step.
    void predict(AudioCodes & frame, const float * hidden, std::vector<float> & next, std::mt19937 & rng) {
        std::vector<float> row(next.size());
        std::array<float, vocabulary> scores;
        std::array<float, 16> bias;
        bias.fill(-INFINITY);
        for (int pos = 0; pos < 16; ++pos) {
            const int group = std::max(0, pos - 1);
            bias[pos] = 0;
            ggml_backend_tensor_set(positions, &pos, 0, sizeof(pos));
            ggml_backend_tensor_set(mask, bias.data(), 0, sizeof(bias));
            ggml_backend_tensor_set(head, &group, 0, sizeof(group));
            ggml_backend_tensor_set(state, pos ? row.data() : hidden, 0, ggml_nbytes(state));
            run();
            if (pos) {
                ggml_backend_tensor_get(logits, scores.data(), 0, sizeof(scores));
                frame[pos] = sample_code(scores.data(), rng);
                embedding(acoustic, group * vocabulary + frame[pos], row.data());
            } else {
                embedding(semantic, frame[0], row.data());
            }
            for (size_t i = 0; i < row.size(); ++i) next[i] += row[i];
        }
    }
};

struct Prompt {
    int first, end;
    std::vector<float> rows, pad;

    Prompt(const llama_model * model, AudioProjector & audio, const std::string & text,
            const std::vector<uint8_t> & sample, int capacity) {
        auto vocab = llama_model_get_vocab(model);
        const int width = audio.weights.width;
        std::map<std::string_view, llama_token> tokens;
        for (int i = 0; i < llama_vocab_n_tokens(vocab); ++i) {
            std::string_view token = llama_vocab_get_text(vocab, i);
            if (token.size() && token.front() == '<') tokens.emplace(token, i);
        }
        auto id = [&](const char * key) {
            auto it = tokens.find(key);
            if (it == tokens.end()) throw std::invalid_argument(std::string("Missing speech token ") + key);
            return it->second;
        };
        first = id("<|codec_0|>");
        end = id("<|codec_eos_token|>");
        if (first + vocabulary > llama_vocab_n_tokens(vocab)) throw std::invalid_argument("Invalid codec vocabulary");
        auto tokenize = [&](const std::string & s) {
            std::vector<llama_token> ids(s.size() + 16);
            int count = llama_tokenize(vocab, s.data(), s.size(), ids.data(), ids.size(), false, false);
            if (count <= 0) throw std::invalid_argument("Speech requires non-empty text");
            ids.resize(count);
            return ids;
        };
        auto body = tokenize(text);
        if (body.size() + 12 > size_t(capacity)) throw std::invalid_argument("Increase the speech context size");
        auto row = [&](llama_token token) {
            std::vector<float> result(width);
            if (llama_model_get_tok_embd_rows(model, &token, 1, result.data()) != result.size()) {
                throw std::invalid_argument("Cannot read speech token embeddings");
            }
            return result;
        };
        auto append = [&](llama_token token, const std::vector<float> & overlay = {}) {
            auto value = row(token);
            for (size_t i = 0; i < overlay.size(); ++i) value[i] += overlay[i];
            rows.insert(rows.end(), value.begin(), value.end());
        };
        append(id("<|im_start|>"));
        for (auto t : tokenize("assistant\n")) append(t);
        auto blank = id("<tts_pad>");
        pad = row(blank);
        // Automatic language selection. Text and codec share each input position.
        append(id("<|codec_nothink|>"), pad);
        append(id("<|codec_think_bos|>"), pad);
        append(id("<|codec_think_eos|>"), pad);
        if (!sample.empty()) append(blank, speaker_vector(audio, sample));
        auto silence = row(id("<|codec_pad|>"));
        append(id("<tts_text_bos>"), silence);
        for (auto t : body) append(t, silence);
        append(id("<tts_text_eod>"), silence);
        append(id("<|codec_bos|>"), pad);
    }
};

} // namespace

std::vector<float> generate_residual_pcm(llama_context * context, const std::string & text,
        const tts::ProjectorWeights & projector, const std::vector<uint8_t> & speaker,
        int seed, int max_frames, const InferenceCheckpoint & checkpoint) {
    const auto model = llama_get_model(context);
    tts::AudioProjector audio(projector, checkpoint);
    if (max_frames < 0 || audio.weights.width != llama_model_n_embd_inp(model) || audio.weights.width != llama_model_n_embd_out(model)) {
        throw std::invalid_argument("Invalid frame limit or incompatible speech projector");
    }
    const int capacity = llama_n_ctx_seq(context);
    Prompt prompt(model, audio, text, speaker, capacity);
    int offset = 0;
    auto feed = [&](std::vector<float> & rows) {
        const int batch_size = std::min(llama_n_batch(context), llama_n_ubatch(context));
        const int count = rows.size() / audio.weights.width;
        for (int i = 0; i < count; i += batch_size) {
            checkpoint();
            llama_batch batch{};
            batch.n_tokens = std::min(count - i, batch_size);
            batch.embd = rows.data() + i * audio.weights.width;
            std::vector<llama_pos> indices(4 * batch.n_tokens);
            for (int j = 0; j < 4; ++j) {
                std::iota(indices.begin() + j * batch.n_tokens, indices.begin() + (j + 1) * batch.n_tokens, offset);
            }
            batch.pos = indices.data();
            if (llama_decode(context, batch)) throw std::runtime_error("Speech backbone decode failed");
            offset += batch.n_tokens;
        }
    };
    feed(prompt.rows);
    std::mt19937 rng(seed == -1 ? std::random_device{}() : uint32_t(seed));
    std::vector<tts::AudioCodes> frames;
    {
        CodePredictor predictor(audio);
        const int limit = std::min(capacity - offset, max_frames ? max_frames : 2048);
        for (int i = 0; i < limit; ++i) {
            auto logits = llama_get_logits_ith(context, -1);
            auto hidden = llama_get_embeddings_ith(context, -1);
            if (!logits || !hidden) throw std::runtime_error("Missing speech logits or hidden state");
            int code = sample_code(logits + prompt.first, rng, logits + prompt.end);
            if (code == vocabulary) break;
            auto & frame = frames.emplace_back();
            frame[0] = code;
            auto next = prompt.pad;
            predictor.predict(frame, hidden, next, rng);
            if (i + 1 < limit) feed(next);
        }
    }
    if (frames.empty()) throw std::runtime_error("No speech frames were generated");
    return tts::WaveformDecoder(audio, frames.size()).decode(frames);
}

} // namespace llama_jni

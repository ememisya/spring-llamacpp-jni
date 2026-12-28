#include "continuous.hpp"
#include "flow.hpp"
#include "tts/codec/mimi.hpp"

#include <cctype>
#include <random>

namespace llama_jni {
namespace {

llama_token special(const llama_vocab * vocab, std::string_view name) {
    for (llama_token id = 0; id < llama_vocab_n_tokens(vocab); ++id) {
        if (name == llama_vocab_get_text(vocab, id)) return id;
    }
    return LLAMA_TOKEN_NULL;
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, std::string text, bool pad_short) {
    for (auto & ch : text) {
        if (ch == '\n' || ch == '\r' || ch == '\t') ch = ' ';
        if (ch == ';') ch = ',';
    }
    const auto start = text.find_first_not_of(' ');
    if (start == std::string::npos) throw std::invalid_argument("Pocket TTS requires text");
    text = text.substr(start, text.find_last_not_of(' ') - start + 1);
    if (text.front() >= 'a' && text.front() <= 'z') text.front() -= 'a' - 'A';
    if (std::isalnum(static_cast<unsigned char>(text.back()))) text += '.';
    if (pad_short && std::count(text.begin(), text.end(), ' ') < 4) text.insert(0, 8, ' ');

    std::vector<llama_token> ids(text.size() + 16);
    const int count = llama_tokenize(vocab, text.data(), text.size(), ids.data(), ids.size(), false, false);
    if (count <= 0) throw std::invalid_argument("Could not tokenize Pocket TTS text");
    ids.resize(count);
    return ids;
}

// Keep sentence punctuation with the preceding words. Prefer a word boundary to cutting
// a long sentence in the middle of a subword or a multi-byte character.
size_t chunk_end(const llama_vocab * vocab, const std::vector<llama_token> & ids, size_t start) {
    const auto limit = start + 50;
    if (ids.size() <= limit) return ids.size();
    size_t sentence = 0, phrase = 0, word = 0;
    for (size_t i = start + 1; i <= limit; ++i) {
        const std::string_view token = llama_vocab_get_text(vocab, ids[i - 1]);
        if (token == "." || token == "!" || token == "?") sentence = i;
        if (token == "," || token == ":") phrase = i;
        const std::string_view next = llama_vocab_get_text(vocab, ids[i]);
        if (next.find("\xe2\x96\x81") == 0) word = i;
    }
    if (sentence) return sentence;
    if (phrase) return phrase;
    return word ? word : limit;
}

// Text and audio use the same KV sequence. llama.cpp supplies positions from the
// sequence length when we alternate token batches and embedding batches.
void feed(llama_context * context, llama_token * tokens, float * embeddings, int rows,
        const tts::AudioProjector & projector) {
    const int batch_size = std::min(llama_n_batch(context), llama_n_ubatch(context));
    for (int offset = 0; offset < rows; offset += batch_size) {
        projector.checkpoint();
        llama_batch batch{};
        batch.n_tokens = std::min(rows - offset, batch_size);
        if (tokens) batch.token = tokens + offset;
        else batch.embd = embeddings + offset * projector.weights.width;
        if (llama_decode(context, batch) != 0) {
            throw std::runtime_error("Pocket TTS backbone decoding failed");
        }
    }
}

} // namespace

std::vector<float> generate_continuous_pcm(llama_context * context, const std::string & text,
        const tts::ProjectorWeights & projector, const std::vector<uint8_t> & speaker,
        int seed, int max_frames, const InferenceCheckpoint & checkpoint) {
    if (max_frames < 0) throw std::invalid_argument("Pocket TTS requires a nonnegative frame limit");
    const auto model = llama_get_model(context);
    const auto vocab = llama_model_get_vocab(model);
    auto audio_bos = special(vocab, "<|audio_bos|>");
    auto voice_bos = special(vocab, "<|bos_before_voice|>");
    if (audio_bos == LLAMA_TOKEN_NULL) throw std::invalid_argument("Missing Pocket TTS audio start token");

    tts::AudioProjector audio(projector, checkpoint);
    if (audio.weights.width != llama_model_n_embd_inp(model) || audio.weights.width != llama_model_n_embd_out(model)) {
        throw std::invalid_argument("Pocket TTS projector does not match the backbone");
    }
    auto ids = tokenize(vocab, text, audio.weights.variant == "english_2026-01");
    auto voice = tts::speaker_embeddings(audio, speaker);
    const int voice_rows = voice.size() / audio.weights.width;
    const int prefix = voice_rows + (voice_bos != LLAMA_TOKEN_NULL);
    const int context_size = llama_n_ctx_seq(context);
    if (prefix + 2 > context_size) throw std::invalid_argument("Pocket TTS voice exceeds the context size");
    if (voice_bos != LLAMA_TOKEN_NULL) feed(context, &voice_bos, nullptr, 1, audio);
    feed(context, nullptr, voice.data(), voice_rows, audio);

    const bool english = audio.weights.variant == "english" || audio.weights.variant == "english_2026-04";
    std::mt19937 rng(seed == -1 ? std::random_device{}() : uint32_t(seed));
    std::normal_distribution<float> normal(0.f, std::sqrt(english ? 0.3f : 0.7f));
    tts::Flow flow(audio, tts::Mimi::latent_size);
    std::vector<float> next(audio.weights.width), pcm;
    int generated = 0;
    for (size_t start = 0; start < ids.size();) {
        if (start && !llama_memory_seq_rm(llama_get_memory(context), 0, prefix, -1)) {
            throw std::runtime_error("Could not reuse the Pocket TTS voice prefix");
        }
        const auto end = chunk_end(vocab, ids, start);
        const int tokens = end - start;
        const int available = context_size - prefix - tokens - 1;
        if (available < 1) throw std::invalid_argument("Increase the Pocket TTS context size for this prompt");
        feed(context, ids.data() + start, nullptr, tokens, audio);
        feed(context, &audio_bos, nullptr, 1, audio);

        // Bound a missing end-of-speech prediction and keep a short tail after a real one.
        const int tail = audio.weights.variant == "french_24l" ? 8 : (tokens <= 6 ? 5 : 3);
        int limit = std::min(available, int(std::ceil((tokens / 3.0 + 2) * tts::Mimi::sample_rate / tts::Mimi::frame_samples)));
        if (max_frames) limit = std::min(limit, max_frames - generated);
        std::vector<float> frames;
        frames.reserve(limit * tts::Mimi::latent_size);
        for (int i = 0; i < limit; ++i) {
            auto hidden = llama_get_embeddings_ith(context, -1);
            if (!hidden) throw std::runtime_error("Pocket TTS backbone returned no hidden state");
            std::array<float, tts::Mimi::latent_size> noise;
            for (auto & v : noise) v = normal(rng);
            frames.resize((i + 1) * tts::Mimi::latent_size);
            if (flow.step(hidden, noise.data(), frames.data() + i * tts::Mimi::latent_size, next.data())) {
                limit = std::min(limit, i + tail);
            }
            if (i + 1 < limit) feed(context, nullptr, next.data(), 1, audio);
        }
        auto samples = tts::Mimi(audio, false, limit).process(frames);
        pcm.insert(pcm.end(), samples.begin(), samples.end());
        generated += limit;
        if (max_frames && generated >= max_frames) break;
        start = end;
    }
    checkpoint();
    return pcm;
}

} // namespace llama_jni

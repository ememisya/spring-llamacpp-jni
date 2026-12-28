#include "projector.hpp"
#include "tts/audio/decoder.hpp"
#include "tts/codec/mimi.hpp"

namespace llama_jni::tts {

ProjectorWeights::ProjectorWeights(SpeechType type, const std::string & path, bool offload, const InferenceCheckpoint & checkpoint)
        : type(type) {
    Weights file(path);
    if (type != SpeechType::Continuous && type != SpeechType::Residual) {
        throw std::invalid_argument("Unsupported audio projector type");
    }
    auto meta = file.gguf.get();
    auto field = [&](const char * key) -> std::string {
        auto id = meta ? gguf_find_key(meta, key) : -1;
        return id >= 0 && gguf_get_kv_type(meta, id) == GGUF_TYPE_STRING ? gguf_get_val_str(meta, id) : "";
    };
    const auto kind = field("clip.gen.audio.projector_type");
    if ((type == SpeechType::Continuous && kind != "pockettts_gen") ||
            (type == SpeechType::Residual && (kind != "qwen3tts_gen" ||
                field("clip.audio.projector_type") != "qwen3tts_spkenc"))) {
        throw std::invalid_argument("Audio projector does not match the speech model: " + path);
    }
    auto dimension = [&](const char * key) {
        const auto id = gguf_find_key(meta, key);
        return id >= 0 && gguf_get_kv_type(meta, id) == GGUF_TYPE_UINT32 ? gguf_get_val_u32(meta, id) : 0u;
    };
    width = dimension("clip.gen.audio.projection_dim");
    if (type == SpeechType::Residual) {
        if (width != 2048 || dimension("clip.gen.audio.embedding_length") != 1024 ||
                dimension("clip.gen.audio.attention.head_count") != 16 ||
                dimension("clip.gen.audio.attention.head_count_kv") != 8 ||
                dimension("clip.gen.audio.block_count") != 5 || dimension("clip.audio.num_mel_bins") != 128) {
            throw std::invalid_argument("Unsupported residual codebook projector dimensions: " + path);
        }
    } else if (width <= 0 || width > 8192 || dimension("clip.gen.audio.embedding_length") != 512 ||
            dimension("clip.gen.audio.attention.head_count") != 8 || dimension("clip.gen.audio.block_count") != 2) {
        throw std::invalid_argument("Unsupported Pocket TTS projector dimensions: " + path);
    }
    variant = field("clip.gen.audio.model_variant");
    constexpr int max_voice_frames = 30 * Mimi::sample_rate / Mimi::frame_samples;
    // Some packs store precomputed conditioning rows instead of a speaker encoder.
    auto it = file.entries.lower_bound("voice.");
    if (type == SpeechType::Continuous && it != file.entries.end() && it->first.compare(0, 6, "voice.") == 0) {
        const auto & shape = it->second.shape;
        if (shape.empty() || shape.size() > 2 || shape.back() != width ||
                (shape.size() == 2 && (shape.front() < 1 || shape.front() > max_voice_frames))) {
            throw std::invalid_argument("Invalid embedded Pocket TTS voice");
        }
        voice.resize(width * (shape.size() == 1 ? 1 : shape.front()));
        file.load(it->first, shape, voice);
    }
    tensors.load(file, offload, checkpoint);
}

std::vector<float> speaker_embeddings(AudioProjector & model, const std::vector<uint8_t> & sample) {
    constexpr int max_voice_frames = 30 * Mimi::sample_rate / Mimi::frame_samples;
    if (sample.empty() && !model.weights.voice.empty()) return model.weights.voice;

    if (sample.empty()) throw std::invalid_argument("Select a voice sample for this speech model");
    auto pcm = decode_mono(sample, Mimi::sample_rate, max_voice_frames * Mimi::frame_samples);
    const int frames = (pcm.size() + Mimi::frame_samples - 1) / Mimi::frame_samples;
    pcm.resize(frames * Mimi::frame_samples);
    return Mimi(model, true, frames).process(pcm);
}

} // namespace llama_jni::tts

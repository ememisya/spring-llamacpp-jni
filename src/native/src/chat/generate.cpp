/**
 * @file generate.cpp
 * Prompt tokenization, encoder outputs, and text generation.
 */

#include "llama_jni_internal.hpp"

#include <algorithm>
#include <cstdint>
#include <iomanip>
#include <sstream>

namespace {

/**
 * Allocates a llama batch and sets its active token count.
 *
 * @param n_tokens number of token entries to allocate
 * @return initialized batch
 */
llama_batch create_initialized_batch(int32_t n_tokens) {
    llama_batch batch = llama_batch_init(n_tokens, 0, 1);
    if (!batch.token || !batch.pos || !batch.n_seq_id || !batch.seq_id || !batch.logits) {
        llama_batch_free(batch);
        throw std::runtime_error("Could not allocate llama batch");
    }
    batch.n_tokens = n_tokens;
    return batch;
}

/**
 * Fills one token entry and its sequence metadata in a llama batch.
 *
 * @param batch batch to update
 * @param index token entry index
 * @param token token ID to store
 * @param pos token position in the sequence
 * @param seq_id sequence ID assigned to the token
 * @param logits whether to request logits for this token
 */
void set_batch_element(
        llama_batch& batch, int32_t index, llama_token token,
        llama_pos pos, llama_seq_id seq_id, int8_t logits) {
    batch.token[index] = token;
    batch.pos[index] = pos;
    batch.n_seq_id[index] = 1;
    batch.seq_id[index][0] = seq_id;
    batch.logits[index] = logits;
}

/**
 * Populates and decodes one chunk of prompt tokens.
 *
 * @param ctx active llama context
 * @param batch reusable batch storage
 * @param tokens complete prompt token sequence
 * @param offset starting token index for this chunk
 * @param count number of tokens in this chunk
 * @param total total prompt token count
 * @return true when llama.cpp decodes the chunk successfully
 */
bool decode_prompt_chunk(
        llama_context* ctx, llama_batch& batch,
        const std::vector<llama_token>& tokens, int32_t offset,
        int32_t count, int32_t total) {
    batch.n_tokens = count;
    for (int32_t i = 0; i < count; ++i) {
        const int32_t pos = offset + i;
        set_batch_element(batch, i, tokens[pos], pos, 0, pos == total - 1);
    }
    return llama_decode(ctx, batch) == 0;
}

/**
 * Feeds a prompt to the decoder in chunks that fit its batch limit.
 *
 * @param ctx active llama context
 * @param tokens prompt token sequence
 * @return true when every prompt chunk decodes successfully
 */
bool feed_prompt_impl(llama_context* ctx, const std::vector<llama_token>& tokens,
        const InferenceCheckpoint& checkpoint) {
    if (!ctx || tokens.empty()) {
        throw std::invalid_argument("A context and nonempty prompt are required");
    }
    const int32_t total = static_cast<int32_t>(tokens.size());
    const int32_t model_batch = static_cast<int32_t>(llama_n_batch(ctx));
    const int32_t batch_size = std::min(std::max(1, model_batch), total);
    llama_batch batch = create_initialized_batch(batch_size);
    struct BatchGuard {
        llama_batch& batch;
        ~BatchGuard() { llama_batch_free(batch); }
    } guard{batch};
    bool success = true;
    for (int32_t offset = 0; offset < total && success; offset += batch_size) {
        if (checkpoint) checkpoint();
        success = decode_prompt_chunk(
            ctx, batch, tokens, offset, std::min(batch_size, total - offset), total);
    }
    if (!success) throw std::runtime_error("Could not decode prompt tokens");
    return success;
}

/**
 * Applies the configured EOS penalty after the soft generation limit.
 *
 * @param ctx active decoder context
 * @param vocab model vocabulary containing the EOS token
 * @param gen_count number of tokens already generated
 * @param soft_limit generation count where the penalty begins
 * @param penalty amount added to the EOS logit
 */
void handle_soft_limit(
        llama_context* ctx, const llama_vocab* vocab,
        int gen_count, int soft_limit, float penalty) {
    if (soft_limit <= 0 || gen_count < soft_limit) return;
    if (float* logits = llama_get_logits_ith(ctx, -1)) logits[llama_vocab_eos(vocab)] += penalty;
}

/**
 * Appends one encoder-vector row to a JSON stream.
 *
 * @param output destination JSON stream
 * @param row row of encoder values
 * @param width number of values in the row
 */
void append_embedding_row(std::ostringstream& output, const float* row, int32_t width) {
    output << "[";
    for (int32_t i = 0; i < width; ++i) {
        if (i) output << ",";
        output << row[i];
    }
    output << "]";
}

/**
 * Formats token embeddings as JSON data.
 * @param embeddings row-major token embedding values
 * @param tokens number of token rows
 * @param width number of dimensions in each row
 * @return serialized embedding data object
 */
std::string format_embedding_data(const float* embeddings, int32_t tokens, int32_t width) {
    std::ostringstream output;
    output << std::setprecision(8) << "{\"n_tokens\":" << tokens
           << ",\"n_embd\":" << width << ",\"embeddings\":[";
    for (int32_t i = 0; i < tokens; ++i) {
        if (i) output << ",";
        append_embedding_row(output, embeddings + static_cast<size_t>(i) * width, width);
    }
    return output.str() + "]}";
}

/**
 * Decodes one generated text token at the supplied position.
 *
 * @param ctx active decoder context
 * @param token generated token ID
 * @param pos sequence position for the token
 * @return true when llama.cpp decodes the token successfully
 */
bool decode_single_token(llama_context* ctx, llama_token token, int32_t pos) {
    llama_batch batch = create_initialized_batch(1);
    set_batch_element(batch, 0, token, pos, 0, 1);
    const bool success = llama_decode(ctx, batch) == 0;
    llama_batch_free(batch);
    return success;
}

/**
 * Encodes a complete token sequence and releases temporary batch storage.
 *
 * @param ctx active encoder context
 * @param tokens token sequence to encode
 * @return true when llama.cpp encodes the batch successfully
 */
bool encode_prompt(llama_context* ctx, const std::vector<llama_token>& tokens) {
    llama_batch batch = create_initialized_batch(static_cast<int32_t>(tokens.size()));
    for (size_t i = 0; i < tokens.size(); ++i)
        set_batch_element(batch, static_cast<int32_t>(i), tokens[i], static_cast<llama_pos>(i), 0, 1);
    const bool success = llama_encode(ctx, batch) == 0;
    llama_batch_free(batch);
    return success;
}

/**
 * Converts one generated token to text and appends it to the output.
 *
 * @param vocab model vocabulary used to decode the token
 * @param token generated token ID
 * @param output destination text string
 * @param on_piece optional receiver for newly generated bytes
 * @return true when token conversion succeeds
 */
bool append_generated_piece(const llama_vocab* vocab, llama_token token, std::string& output,
        const TokenPieceCallback& on_piece) {
    char buffer[256];
    const int32_t length = llama_token_to_piece(vocab, token, buffer, sizeof(buffer), 0, true);
    if (length < 0) return false;
    output.append(buffer, static_cast<size_t>(length));
    if (on_piece && length > 0) on_piece({buffer, static_cast<size_t>(length)});
    return true;
}

} // namespace

/**
 * Formats encoder-only vectors under the /encoder result field.
 *
 * @param embeddings row-major encoder vectors
 * @param tokens number of token rows
 * @param width vector width
 * @return serialized JSON response
 */
std::string format_embeddings_result_json(const float* embeddings, int32_t tokens, int32_t width) {
    return "{\"result\":" + format_embedding_data(embeddings, tokens, width) + "}";
}

/**
 * Feeds a token prompt in batches that fit the active context.
 *
 * @param ctx active decoder context
 * @param tokens prompt token sequence
 * @return true when every prompt chunk decodes successfully
 */
bool feed_prompt(llama_context* ctx, const std::vector<llama_token>& tokens,
        const InferenceCheckpoint& checkpoint) {
    return feed_prompt_impl(ctx, tokens, checkpoint);
}

void fit_encoder_input(std::vector<llama_token>& tokens, size_t limit, llama_token bos, llama_token eos) {
    if (tokens.size() <= limit) return;

    const bool starts_with_bos = tokens.front() == bos;
    const bool ends_with_eos = tokens.back() == eos;
    const size_t special_tokens = static_cast<size_t>(starts_with_bos) + ends_with_eos;
    if (limit <= special_tokens) {
        throw std::invalid_argument("Encoder needs room for at least one content token plus its special tokens");
    }
    tokens.resize(limit);
    if (ends_with_eos) tokens.back() = eos;
}

/**
 * Runs an encoder and serializes the resulting token embeddings.
 *
 * @param ctx active encoder context
 * @param model loaded encoder model
 * @param prompt_tokens encoded input token IDs
 * @return JSON encoder result
 */
std::string run_encoder_inference(
        llama_context* ctx, const llama_model* model, const std::vector<llama_token>& prompt_tokens) {
    if (!ctx || !model || prompt_tokens.empty()) {
        throw std::invalid_argument("A model, context, and nonempty encoder prompt are required");
    }
    if (prompt_tokens.size() > std::min(llama_n_ctx(ctx), llama_n_ubatch(ctx))) {
        throw std::invalid_argument("Encoder prompt exceeds the context or micro-batch size");
    }
    if (!encode_prompt(ctx, prompt_tokens)) {
        throw std::runtime_error("Encoder inference failed");
    }
    const int32_t width = llama_model_n_embd_out(model);
    const float* embeddings = llama_get_embeddings(ctx);
    if (width <= 0 || !embeddings) {
        throw std::runtime_error("Encoder embeddings are unavailable");
    }
    return format_embeddings_result_json(embeddings, static_cast<int32_t>(prompt_tokens.size()), width);
}

/**
 * Generates ordinary chat text until EOS or the configured token limit.
 * @param ctx active decoder context
 * @param sampler configured sampler chain
 * @param vocab model vocabulary
 * @param prompt_tokens tokenized prompt
 * @param max_tokens maximum generated token count
 * @param soft_limit token count where EOS penalty starts
 * @param soft_limit_penalty adjustment applied to the EOS logit
 * @param on_piece optional receiver for newly generated bytes
 * @return generated UTF-8 text
 */
std::string run_generation_loop(
        llama_context* ctx, llama_sampler* sampler, const llama_vocab* vocab,
        const std::vector<llama_token>& prompt_tokens, int32_t max_tokens,
        int32_t soft_limit, float soft_limit_penalty, const TokenPieceCallback& on_piece,
        const InferenceCheckpoint& checkpoint) {
    if (!ctx || !sampler || !vocab) {
        throw std::invalid_argument("Context, sampler, and vocabulary are required");
    }
    if (max_tokens < 0) throw std::invalid_argument("Maximum token count cannot be negative");
    if (!feed_prompt(ctx, prompt_tokens, checkpoint)) {
        throw std::runtime_error("Could not decode prompt in context");
    }
    std::string output;
    int32_t pos = static_cast<int32_t>(prompt_tokens.size());
    for (int32_t generated = 0; generated < max_tokens; ++generated) {
        if (checkpoint) checkpoint();
        handle_soft_limit(ctx, vocab, generated, soft_limit, soft_limit_penalty);
        const llama_token token = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        if (!append_generated_piece(vocab, token, output, on_piece)) {
            throw std::runtime_error("Could not decode generated token");
        }
        if (generated + 1 < max_tokens && !decode_single_token(ctx, token, pos++)) {
            throw std::runtime_error("Could not decode generated token in context");
        }
    }
    return output;
}

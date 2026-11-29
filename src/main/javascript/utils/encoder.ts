import type { EncoderEmbeddings, EncoderResponse } from '@/types'

/** Checks that encoder output contains a complete finite token-by-dimension matrix. */
export function validateEncoderEmbeddings(output: EncoderEmbeddings): void {
  const validMetadata =
    Number.isInteger(output.n_tokens) &&
    output.n_tokens > 0 &&
    Number.isInteger(output.n_embd) &&
    output.n_embd > 0
  const validRows =
    Array.isArray(output.embeddings) &&
    output.embeddings.length === output.n_tokens &&
    output.embeddings.every(
      (row) =>
        Array.isArray(row) &&
        row.length === output.n_embd &&
        row.every((value) => Number.isFinite(value)),
    )
  if (!validMetadata || !validRows) {
    throw new Error('Encoder returned invalid embeddings.')
  }
}

/** Extracts token embeddings from encoder-only or encoder-decoder response JSON. */
export function extractEncoderEmbeddings(
  output: EncoderResponse,
): EncoderEmbeddings {
  const embeddings =
    typeof output.result === 'object' && output.result !== null
      ? output.result
      : output
  if (
    typeof embeddings.n_tokens !== 'number' ||
    typeof embeddings.n_embd !== 'number' ||
    !Array.isArray(embeddings.embeddings)
  ) {
    throw new Error('Encoder response did not include embeddings.')
  }
  const result: EncoderEmbeddings = {
    n_tokens: embeddings.n_tokens,
    n_embd: embeddings.n_embd,
    embeddings: embeddings.embeddings,
  }
  validateEncoderEmbeddings(result)
  return result
}

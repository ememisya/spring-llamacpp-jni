import type { EncoderEmbeddings } from '@/types'
import { isFiniteNumber, isRecord } from './json'

/** Checks that encoder output contains a complete finite token-by-dimension matrix. */
function validateEncoderEmbeddings(output: {
  n_tokens: number
  n_embd: number
  embeddings: unknown[]
}): asserts output is EncoderEmbeddings {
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
        row.every(isFiniteNumber),
    )
  if (!validMetadata || !validRows) {
    throw new Error('Encoder returned invalid embeddings.')
  }
}

/** Extracts token embeddings from the encoder result. */
export function extractEncoderEmbeddings(output: unknown): EncoderEmbeddings {
  const embeddings = isRecord(output) ? output.result : undefined
  if (
    !isRecord(embeddings) ||
    typeof embeddings.n_tokens !== 'number' ||
    typeof embeddings.n_embd !== 'number' ||
    !Array.isArray(embeddings.embeddings)
  ) {
    throw new Error('Encoder response did not include embeddings.')
  }
  const result = {
    n_tokens: embeddings.n_tokens,
    n_embd: embeddings.n_embd,
    embeddings: embeddings.embeddings,
  }
  validateEncoderEmbeddings(result)
  return result
}

import { describe, expect, it } from 'vitest'
import {
  extractEncoderEmbeddings,
  validateEncoderEmbeddings,
} from '@/utils/encoder'

describe('encoder embeddings', () => {
  it('accepts an embedding matrix matching its metadata', () => {
    expect(() =>
      validateEncoderEmbeddings({
        n_tokens: 2,
        n_embd: 2,
        embeddings: [
          [0.25, 0.75],
          [0.5, 0.5],
        ],
      }),
    ).not.toThrow()
  })

  it('rejects incomplete or non-finite embedding matrices', () => {
    expect(() =>
      validateEncoderEmbeddings({
        n_tokens: 2,
        n_embd: 2,
        embeddings: [[0.25, Number.NaN]],
      }),
    ).toThrow('Encoder returned invalid embeddings.')
  })

  it('extracts embeddings nested in encoder-only result data', () => {
    expect(
      extractEncoderEmbeddings({
        result: {
          n_tokens: 1,
          n_embd: 2,
          embeddings: [[0.25, 0.75]],
        },
      }),
    ).toEqual({
      n_tokens: 1,
      n_embd: 2,
      embeddings: [[0.25, 0.75]],
    })
  })

  it('extracts top-level embeddings when result contains decoder text', () => {
    expect(
      extractEncoderEmbeddings({
        result: 'generated decoder output',
        n_tokens: 1,
        n_embd: 2,
        embeddings: [[0.5, 0.5]],
      }),
    ).toEqual({
      n_tokens: 1,
      n_embd: 2,
      embeddings: [[0.5, 0.5]],
    })
  })

  it('rejects responses without embeddings', () => {
    expect(() => extractEncoderEmbeddings({ result: 'decoder text' })).toThrow(
      'Encoder response did not include embeddings.',
    )
  })
})

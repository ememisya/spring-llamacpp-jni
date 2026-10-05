import { describe, expect, it } from 'vitest'
import { extractEncoderEmbeddings } from '@/utils/encoder'

describe('encoder embeddings', () => {
  it('rejects incomplete or non-finite embedding matrices', () => {
    expect(() =>
      extractEncoderEmbeddings({
        result: { n_tokens: 2, n_embd: 2, embeddings: [[0.25, Number.NaN]] },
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

  it('rejects responses without embeddings', () => {
    expect(() => extractEncoderEmbeddings({ result: 'decoder text' })).toThrow(
      'Encoder response did not include embeddings.',
    )
  })

  it('rejects nonnumeric values from parsed JSON', () => {
    expect(() =>
      extractEncoderEmbeddings({
        result: { n_tokens: 1, n_embd: 1, embeddings: [['0.5']] },
      }),
    ).toThrow('Encoder returned invalid embeddings.')
  })
})

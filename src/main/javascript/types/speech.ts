import type { FeatureSlots } from '@/domain/feature-slots'

export const DEFAULT_FEATURE_SLOT_OPTIONS = {
  encoderScope: 'PER_RESPONSE',
  ttsScope: 'PER_SENTENCE',
  loadOrder: 'SEQUENTIAL',
} as const satisfies Pick<
  FeatureSlots,
  'encoderScope' | 'ttsScope' | 'loadOrder'
>

/** Shape of the encoder's native JSON output. */
export interface EncoderEmbeddings {
  n_tokens: number
  n_embd: number
  embeddings: number[][]
}

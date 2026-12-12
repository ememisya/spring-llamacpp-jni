// Generated from Java during Maven process-classes.

import type { FeatureLoadOrder } from '@/domain/feature-load-order'
import type { SpeechScope } from '@/domain/speech-scope'

export interface FeatureSlotsRequest {
  bertModelId: number | null
  t5ModelId: number | null
  ttsModelId: number | null
  encoderScope: SpeechScope
  ttsScope: SpeechScope
  loadOrder: FeatureLoadOrder
  summaryModelId: number | null
}

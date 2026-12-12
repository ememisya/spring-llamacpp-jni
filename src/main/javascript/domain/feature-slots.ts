// Generated from Java during Maven process-classes.

import type { FeatureLoadOrder } from './feature-load-order'
import type { SpeechScope } from './speech-scope'

export interface FeatureSlots {
  encoderScope: SpeechScope
  ttsScope: SpeechScope
  loadOrder: FeatureLoadOrder
  summaryModelId: number | null
  bertModelId: number | null
  t5ModelId: number | null
  ttsModelId: number | null
}

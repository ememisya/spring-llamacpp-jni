// Generated from Java during Maven process-classes.

import type { FeatureLoadOrder } from './feature-load-order'
import type { SpeechScope } from './speech-scope'

export interface FeatureSlots {
  encoderScope: SpeechScope
  ttsScope: SpeechScope
  loadOrder: FeatureLoadOrder
  bertModelId: number | null
  t5ModelId: number | null
  ttsModelId: number | null
  pocketTtsProjectorId: number | null
  qwen3TtsProjectorId: number | null
  summaryModelId: number | null
  scenePromptModelId: number | null
  fluxEncoderId: number | null
  fluxModelId: number | null
  fluxVaeId: number | null
  fluxClipId: number | null
  fluxT5Id: number | null
  fluxMistralId: number | null
  fluxQwenId: number | null
  flux1VaeId: number | null
  fluxPupId: number | null
  fluxLoraId: number | null
}

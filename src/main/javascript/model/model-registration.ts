// Generated from Java during Maven process-classes.

import type { ModelPurpose } from '@/domain/model-purpose'
import type { TtsDescriptionRuleSettings } from './tts-description-rule-settings'

export interface ModelRegistration {
  id: number
  label: string
  path: string
  gpuLayers: number
  purpose: ModelPurpose
  ttsDescriptionRules: TtsDescriptionRuleSettings[]
}

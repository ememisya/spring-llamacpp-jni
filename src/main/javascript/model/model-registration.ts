// Generated from Java during Maven process-classes.

import type { FluxParams } from '@/domain/flux-params'
import type { ModelPurpose } from '@/domain/model-purpose'
import type { ScenePromptParams } from '@/domain/scene-prompt-params'
import type { SummaryParams } from '@/domain/summary-params'
import type { TtsDescriptionRuleSettings } from './tts-description-rule-settings'
import type { TtsParams } from '@/domain/tts-params'

export interface ModelRegistration {
  id: number
  label: string
  path: string
  gpuLayers: number
  purpose: ModelPurpose
  ttsDescriptionRules: TtsDescriptionRuleSettings[]
  summaryParams?: SummaryParams | null
  scenePromptParams?: ScenePromptParams | null
  ttsParams?: TtsParams | null
  adapterWeight?: number | null
  fluxParams?: FluxParams | null
}

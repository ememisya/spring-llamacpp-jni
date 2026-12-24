// Generated from Java during Maven process-classes.

import type { FluxParams } from './flux-params'
import type { ModelPurpose } from './model-purpose'
import type { ScenePromptParams } from './scene-prompt-params'
import type { SummaryParams } from './summary-params'
import type { TtsParams } from './tts-params'

export interface ModelEntry {
  id: number
  label: string
  path: string
  gpuLayers: number
  purpose: ModelPurpose
  summaryParams?: SummaryParams | null
  scenePromptParams?: ScenePromptParams | null
  ttsParams?: TtsParams | null
  fluxParams?: FluxParams | null
  adapterWeight?: number | null
}

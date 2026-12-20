// Generated from Java during Maven process-classes.

import type { FluxParams } from './flux-params'
import type { ModelPurpose } from './model-purpose'

export interface ImageDetails {
  prompt: string
  negativePrompt?: string | null
  modelId?: number | null
  model?: string | null
  purpose?: ModelPurpose | null
  params?: FluxParams | null
  imageToImage?: boolean | null
}

// Generated from Java during Maven process-classes.

import type { ModelPurpose } from '@/domain/model-purpose'

export interface ModelEntryRequest {
  label: string
  path: string
  gpuLayers: number
  purpose: ModelPurpose
}

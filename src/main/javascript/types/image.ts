import type {
  FeatureSlots,
  ImageDetails,
  ModelEntry,
  ModelPurpose,
} from '@/domain'

export const TRANSFORMERS: readonly ModelPurpose[] = [
  'FLUX_1',
  'FLUX_2',
  'FLUX_2_KLEIN',
  'FLUX_2_KLEIN_BASE',
  'FLUX',
  'FLUX_3_KLEIN_BASE',
]

interface ImageStage {
  purpose: ModelPurpose
  field: Extract<keyof FeatureSlots, `${string}Id`>
  label: string
  optional?: boolean
  hint?: string
}

export const IMAGE_STAGES: readonly ImageStage[] = [
  {
    purpose: 'FLUX_ENCODER',
    field: 'fluxEncoderId',
    label: 'fluxEncoderPurpose',
  },
  { purpose: 'FLUX', field: 'fluxModelId', label: 'fluxModelPurpose' },
  { purpose: 'FLUX_VAE', field: 'fluxVaeId', label: 'fluxVaePurpose' },
  { purpose: 'FLUX_1', field: 'fluxModelId', label: 'flux1ModelPurpose' },
  { purpose: 'FLUX_2', field: 'fluxModelId', label: 'flux2ModelPurpose' },
  { purpose: 'FLUX_2_KLEIN', field: 'fluxModelId', label: 'flux2KleinPurpose' },
  {
    purpose: 'FLUX_2_KLEIN_BASE',
    field: 'fluxModelId',
    label: 'flux2BasePurpose',
  },
  {
    purpose: 'FLUX_3_KLEIN_BASE',
    field: 'fluxModelId',
    label: 'flux3BasePurpose',
  },
  { purpose: 'FLUX_QWEN', field: 'fluxQwenId', label: 'fluxQwenPurpose' },
  { purpose: 'FLUX_CLIP', field: 'fluxClipId', label: 'fluxClipPurpose' },
  { purpose: 'FLUX_T5', field: 'fluxT5Id', label: 'fluxT5Purpose' },
  { purpose: 'FLUX_1_VAE', field: 'flux1VaeId', label: 'flux1VaePurpose' },
  {
    purpose: 'FLUX_MISTRAL',
    field: 'fluxMistralId',
    label: 'fluxMistralPurpose',
  },
  {
    purpose: 'SCENE_PROMPT',
    field: 'scenePromptModelId',
    label: 'scenePromptModelPurpose',
    optional: true,
    hint: 'scenePromptSlotHint',
  },
  {
    purpose: 'FLUX_PUP',
    field: 'fluxPupId',
    label: 'fluxPupPurpose',
    optional: true,
    hint: 'fluxPupSlotHint',
  },
  {
    purpose: 'FLUX_LORA',
    field: 'fluxLoraId',
    label: 'fluxLoraPurpose',
    optional: true,
  },
]

export function referenceUrl(base64: string) {
  return `data:image/${base64.startsWith('iVBOR') ? 'png' : 'jpeg'};base64,${base64}`
}

export function imageModelId(
  details: ImageDetails | undefined,
  models: ModelEntry[],
) {
  if (!details) return
  if (details.modelId != null) {
    return models.find(
      (entry) =>
        entry.id === details.modelId && TRANSFORMERS.includes(entry.purpose),
    )?.id
  }
  // Older transcripts only recorded the display label and transformer family.
  const matches = models.filter(
    (entry) =>
      entry.label === details.model &&
      entry.purpose === details.purpose &&
      TRANSFORMERS.includes(entry.purpose),
  )
  return matches.length === 1 ? matches[0]?.id : undefined
}

export function isFlux3(purpose?: ModelPurpose | null) {
  return purpose === 'FLUX' || purpose === 'FLUX_3_KLEIN_BASE'
}

export function imageInputLimit(purpose?: ModelPurpose | null): number {
  switch (purpose) {
    case 'FLUX_1':
      return 1
    case 'FLUX_2_KLEIN':
    case 'FLUX_2_KLEIN_BASE':
      return 4
    case 'FLUX_2':
    case 'FLUX':
    case 'FLUX_3_KLEIN_BASE':
      return 10
    default:
      return 0
  }
}

export function supportsNegativePrompt(purpose?: ModelPurpose | null) {
  return purpose === 'FLUX_2_KLEIN_BASE' || purpose === 'FLUX_3_KLEIN_BASE'
}

export function automaticBackend(purpose: ModelPurpose) {
  return ['FLUX_VAE', 'FLUX_1_VAE', 'FLUX_CLIP'].includes(purpose)
}

export function requiredStages(purpose?: ModelPurpose): ModelPurpose[] {
  switch (purpose) {
    case 'FLUX_1':
      return ['FLUX_CLIP', 'FLUX_T5', 'FLUX_1_VAE']
    case 'FLUX_2_KLEIN':
    case 'FLUX_2_KLEIN_BASE':
      return ['FLUX_QWEN', 'FLUX_VAE']
    case 'FLUX_2':
      return ['FLUX_MISTRAL', 'FLUX_VAE']
    default:
      return ['FLUX_ENCODER', 'FLUX_VAE']
  }
}

// One transformer selector is shared by all families. Optional slots remain
// visible even while the user changes transformers or supplies missing models.
export function imageStagesFor(purpose?: ModelPurpose) {
  const required = requiredStages(purpose)
  return IMAGE_STAGES.filter(
    (stage) =>
      stage.purpose === 'FLUX' ||
      stage.optional ||
      required.includes(stage.purpose),
  )
}

// A catalog can contain complete and incomplete pipelines at the same time.
// Only the active transformer and its assigned inputs determine availability.
export function availableTransformer(
  models: ModelEntry[],
  slots: FeatureSlots | null,
) {
  if (!slots) return null
  const selected = (id: number | null) =>
    models.find((entry) => entry.id === id)
  const purpose = selected(slots.fluxModelId)?.purpose
  if (!purpose || !TRANSFORMERS.includes(purpose)) return null
  return requiredStages(purpose).every((role) => {
    const stage = IMAGE_STAGES.find((item) => item.purpose === role)
    return stage && selected(slots[stage.field])?.purpose === role
  })
    ? purpose
    : null
}

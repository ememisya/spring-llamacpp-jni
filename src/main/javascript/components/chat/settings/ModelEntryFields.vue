<template>
  <v-text-field
    v-model="draft.label"
    :label="t('modelEntryLabel')"
    maxlength="255"
    required
    :disabled="disabled"
    @change="emit('save', 'label')"
  />
  <v-select
    :model-value="draft.purpose"
    :items="purposes"
    :label="t('modelPurposeLabel')"
    :disabled="disabled"
    @update:model-value="emit('purpose', $event)"
  />
  <v-text-field
    v-model="draft.path"
    :label="
      t(
        ['FLUX_LORA', 'FLUX_T5'].includes(draft.purpose)
          ? 'imageWeightsPath'
          : automaticBackend(draft.purpose)
            ? 'vaeFilePath'
            : 'modelFilePath',
      )
    "
    maxlength="4096"
    :hint="
      engine?.projector
        ? t('ttsProjectorFilesHint')
        : isProjector
          ? t('ttsProjectorHint')
          : undefined
    "
    :persistent-hint="!!engine?.projector || isProjector"
    required
    :disabled="disabled"
    @change="emit('save', 'path')"
  />
  <v-text-field
    v-if="!isFlux && !isProjector"
    v-model.number="draft.gpuLayers"
    :label="t('gpuLayersLabel')"
    :hint="t('gpuLayersHint')"
    type="number"
    min="-1"
    step="1"
    required
    :disabled="disabled"
    @change="emit('save', 'gpuLayers')"
  />
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ModelEntryRequest } from '@/model'
  import { automaticBackend } from '@/types/image'
  import { speechEngine } from '@/utils/speech'

  const draft = defineModel<ModelEntryRequest>({ required: true })
  defineProps<{
    disabled: boolean
    purposes: { title: string; value: string }[]
    isProjector: boolean
  }>()
  const emit = defineEmits<{
    save: [field: keyof ModelEntryRequest]
    purpose: [purpose: ModelEntryRequest['purpose']]
  }>()
  const { t } = useI18n()
  const engine = computed(() => speechEngine(draft.value.purpose))
  const isFlux = computed(() => draft.value.purpose.startsWith('FLUX'))
</script>

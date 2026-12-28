<template>
  <div>
    <template v-if="purpose === 'FLUX_LORA'">
      <ChatSettingsNumberInput
        v-if="adapterWeight != null"
        :model-value="adapterWeight"
        :label="$t('adapterWeight')"
        :hint="$t('adapterWeightHint')"
        persistent-hint
        :step="0.05"
        :precision="null"
        :disabled="disabled"
        @update:model-value="emit('update:adapterWeight', $event)"
      />
    </template>
    <ChatSettingsNumberInput
      v-else-if="!automaticBackend(purpose)"
      :model-value="gpuLayers"
      :label="$t('gpuLayersLabel')"
      :hint="$t('imageGpuLayersHint')"
      :min="-1"
      :precision="0"
      persistent-hint
      :disabled="disabled"
      @update:model-value="emit('update:gpuLayers', $event)"
    />
    <ChatSettingsNumberInput
      v-if="purpose === 'FLUX_ENCODER' && contextSize != null"
      :model-value="contextSize"
      :label="$t('fluxPromptLimit')"
      :hint="$t('fluxPromptLimitHint')"
      :min="1"
      :max="4096"
      :precision="0"
      persistent-hint
      :disabled="disabled"
      @update:model-value="emit('update:contextSize', $event)"
    />
    <template v-if="params">
      <div class="image-dimensions">
        <ChatSettingsNumberInput
          v-for="axis in dimensions"
          :key="axis"
          :model-value="params[axis]"
          :label="$t(axis === 'width' ? 'fluxWidth' : 'fluxHeight')"
          :min="64"
          :max="1024"
          :step="16"
          :precision="0"
          suffix="px"
          :disabled="disabled"
          @update:model-value="update(axis, $event)"
        />
      </div>
      <ChatSettingsNumberInput
        :model-value="params.steps"
        :label="$t('fluxSteps')"
        :min="1"
        :max="100"
        :precision="0"
        :disabled="disabled"
        @update:model-value="update('steps', $event)"
      />
      <ChatSettingsNumberInput
        :model-value="params.shift"
        :label="$t('fluxShift')"
        :min="0.01"
        :step="0.5"
        :precision="null"
        :disabled="disabled"
        @update:model-value="update('shift', $event)"
      />
      <ChatSettingsNumberInput
        :model-value="params.guidanceScale"
        :label="$t('guidanceScale')"
        :min="0"
        :hint="purpose === 'FLUX' ? $t('fluxGuidanceHint') : undefined"
        persistent-hint
        :step="0.1"
        :precision="null"
        :disabled="disabled"
        @update:model-value="update('guidanceScale', $event)"
      />
      <ChatSettingsNumberInput
        :model-value="params.seed ?? null"
        :label="$t('rngSeedTitle')"
        :hint="$t('fluxSeedHint')"
        :min="-2147483648"
        :max="2147483647"
        :precision="0"
        clearable
        persistent-hint
        :disabled="disabled"
        @update:model-value="update('seed', $event)"
      />
      <ChatSettingsNumberInput
        :model-value="params.capacity"
        :label="$t('fluxCapacity')"
        :hint="$t('fluxCapacityHint')"
        :min="32768"
        :max="262144"
        :step="4096"
        :precision="0"
        :disabled="disabled"
        @update:model-value="update('capacity', $event)"
      />
      <ChatSettingsNumberInput
        v-if="!isFlux3(purpose)"
        :model-value="params.strength"
        :label="$t('fluxStrength')"
        :hint="$t('fluxStrengthHint')"
        :min="0.01"
        :max="1"
        :step="0.05"
        :precision="null"
        :disabled="disabled"
        @update:model-value="update('strength', $event)"
      />
    </template>
  </div>
</template>

<script setup lang="ts">
  import { automaticBackend, isFlux3 } from '@/types/image'
  import type { FluxParams, ModelPurpose } from '@/domain'
  import ChatSettingsNumberInput from './ChatSettingsNumberInput.vue'

  const dimensions = ['width', 'height'] as const
  const props = defineProps<{
    adapterWeight?: number | null
    purpose: ModelPurpose
    gpuLayers: number
    contextSize: number | undefined
    params: FluxParams | null | undefined
    disabled: boolean
  }>()
  const emit = defineEmits<{
    'update:adapterWeight': [weight: number]
    'update:gpuLayers': [layers: number]
    'update:contextSize': [size: number]
    'update:params': [params: FluxParams]
  }>()

  function update<K extends keyof FluxParams>(key: K, value: FluxParams[K]) {
    if (props.params) emit('update:params', { ...props.params, [key]: value })
  }
</script>

<style scoped>
  .image-dimensions {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(12rem, 100%), 1fr));
    column-gap: 12px;
  }
</style>

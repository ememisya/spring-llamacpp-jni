<template>
  <div>
    <VoiceSampleInput
      v-if="engine.projector"
      :model-id="modelId"
      :disabled="!!disabled"
    />
    <v-radio-group
      v-model="streamGeneration"
      :label="$t('ttsGenerationMode')"
      inline
      hide-details
      :disabled="!!disabled"
    >
      <v-radio :value="false" :label="$t('concurrentContextsTitle')" />
      <v-radio
        :value="true"
        :label="$t(codebooks ? 'featureSlotsStreamGeneration' : 'ttsServerWav')"
      />
    </v-radio-group>
    <div v-if="!streamGeneration" class="ms-4 mb-4">
      <p v-if="maxSpeechContexts > 0" class="text-caption mt-1">
        {{ $t('ttsServerContextLimit', { limit: $n(maxSpeechContexts) }) }}
      </p>
      <v-radio-group
        v-model="capacityMode"
        :label="$t('ttsCapacityMode')"
        inline
        hide-details
        :disabled="!!disabled"
      >
        <v-radio value="count" :label="$t('ttsContextCount')" />
        <v-radio value="memory" :label="$t('ttsGpuMemoryTarget')" />
      </v-radio-group>
      <ChatSettingsNumberInput
        v-if="capacityMode === 'count'"
        :model-value="ttsParams.concurrentContexts"
        :label="$t('ttsContextCount')"
        :hint="$t('concurrentContextsHint')"
        :min="1"
        :precision="0"
        :step="1"
        density="compact"
        persistent-hint
        :disabled="!!disabled"
        @update:model-value="updateTtsParam('concurrentContexts', $event)"
      />
      <ChatSettingsNumberInput
        v-else
        :model-value="
          ttsParams.gpuMemoryBudgetMiB ?? DEFAULT_GPU_MEMORY_TARGET_MIB
        "
        :label="$t('ttsGpuMemoryBudgetTitle')"
        :hint="
          $t('ttsGpuMemoryBudgetHint', {
            size: $n(contextSize),
          })
        "
        :min="1"
        :max="2147483647"
        :precision="0"
        :disabled="!!disabled"
        density="compact"
        persistent-hint
        @update:model-value="updateTtsParam('gpuMemoryBudgetMiB', $event)"
      />
    </div>
    <p v-if="streamGeneration" class="text-caption mt-1 ms-4">
      {{ $t(codebooks ? 'ttsStreamModeHint' : 'ttsServerWavHint') }}
    </p>
    <v-row v-if="codebooks && streamGeneration">
      <v-col cols="12" sm="6">
        <ChatSettingsNumberInput
          v-model="playSteps"
          label="play_steps"
          :min="1"
          :max="2147483647"
          :precision="0"
          :placeholder="String(DEFAULT_CODEC_PLAY_STEPS)"
          :hint="$t('featureSlotsPlayStepsHint')"
          :disabled="!!disabled"
          density="compact"
          persistent-hint
        />
      </v-col>
      <v-col cols="12" sm="6">
        <ChatSettingsNumberInput
          v-model="stride"
          label="stride"
          :min="0"
          :max="2147483647"
          :precision="0"
          :placeholder="$t('featureSlotsAutomaticStride')"
          :hint="$t('featureSlotsStrideHint')"
          :disabled="!!disabled"
          density="compact"
          persistent-hint
          clearable
        />
      </v-col>
    </v-row>
    <ChatSettingsNumberInput
      v-if="codebooks"
      :model-value="ttsParams.repeatPenalty"
      :label="$t('repeatPenaltyTitle')"
      :hint="$t('ttsRepeatPenaltyHint')"
      :min="1"
      :step="0.01"
      :precision="null"
      :disabled="!!disabled"
      density="compact"
      persistent-hint
      @update:model-value="updateTtsParam('repeatPenalty', $event)"
    />
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { getMaxSpeechContexts } from '@/utils/frontend-config'
  import type { SpeechEngine } from '@/utils/speech'
  import type { TtsParams } from '@/domain'
  import { DEFAULT_CODEC_PLAY_STEPS } from '@/types'
  import VoiceSampleInput from './VoiceSampleInput.vue'
  import ChatSettingsNumberInput from './ChatSettingsNumberInput.vue'

  const ttsParams = defineModel<TtsParams>('params', { required: true })
  const props = defineProps<{
    modelId: number
    engine: SpeechEngine
    contextSize: number
    disabled?: boolean
  }>()
  const codebooks = computed(() => !props.engine.projector)
  const maxSpeechContexts = computed(getMaxSpeechContexts)
  const streamGeneration = computed({
    get: () => ttsParams.value.streamGeneration ?? false,
    set: (value) => updateTtsParam('streamGeneration', value),
  })
  const DEFAULT_GPU_MEMORY_TARGET_MIB = 4096
  const capacityMode = computed({
    get: () =>
      ttsParams.value.gpuMemoryBudgetMiB == null ? 'count' : 'memory',
    set: (value) => {
      updateTtsParam(
        'gpuMemoryBudgetMiB',
        value === 'memory' ? DEFAULT_GPU_MEMORY_TARGET_MIB : null,
      )
    },
  })
  const playSteps = computed({
    get: () => ttsParams.value.playSteps ?? DEFAULT_CODEC_PLAY_STEPS,
    set: (value: number) => updateTtsParam('playSteps', value),
  })
  const stride = computed({
    get: () => ttsParams.value.stride ?? null,
    set: (value: number | null) => updateTtsParam('stride', value),
  })

  function updateTtsParam<K extends keyof TtsParams>(
    key: K,
    value: TtsParams[K],
  ) {
    ttsParams.value = { ...ttsParams.value, [key]: value }
  }
</script>

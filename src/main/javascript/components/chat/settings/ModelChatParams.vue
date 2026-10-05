<template>
  <div>
    <template v-if="purpose === 'TTS'">
      <v-radio-group
        v-model="streamGeneration"
        :label="$t('ttsGenerationMode')"
        inline
        hide-details
        :disabled="!!disabled"
      >
        <v-radio :value="false" :label="$t('concurrentContextsTitle')" />
        <v-radio :value="true" :label="$t('featureSlotsStreamGeneration')" />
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
          :model-value="
            settings.concurrentContexts ?? DEFAULT_TTS_CONCURRENT_CONTEXTS
          "
          :label="$t('ttsContextCount')"
          :hint="$t('concurrentContextsHint')"
          :min="1"
          :precision="0"
          :step="1"
          density="compact"
          persistent-hint
          :disabled="!!disabled"
          @update:model-value="updateSetting('concurrentContexts', $event)"
        />
        <ChatSettingsNumberInput
          v-else
          :model-value="
            settings.gpuMemoryBudgetMiB ?? DEFAULT_GPU_MEMORY_TARGET_MIB
          "
          :label="$t('ttsGpuMemoryBudgetTitle')"
          :hint="
            $t('ttsGpuMemoryBudgetHint', {
              size: $n(settings.contextSize),
            })
          "
          :min="1"
          :max="2147483647"
          :precision="0"
          :disabled="!!disabled"
          density="compact"
          persistent-hint
          @update:model-value="updateSetting('gpuMemoryBudgetMiB', $event)"
        />
      </div>
      <p v-if="streamGeneration" class="text-caption mt-1 ms-4">
        {{ $t('ttsStreamModeHint') }}
      </p>
      <v-row v-if="streamGeneration">
        <v-col cols="12" sm="6">
          <ChatSettingsNumberInput
            v-model="playSteps"
            label="play_steps"
            :min="1"
            :max="2147483647"
            :precision="0"
            :placeholder="String(DEFAULT_PARLER_PLAY_STEPS)"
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
        :model-value="settings.ttsRepeatPenalty ?? 1"
        :label="$t('repeatPenaltyTitle')"
        :hint="$t('ttsRepeatPenaltyHint')"
        :min="1"
        :step="0.01"
        :precision="null"
        :disabled="!!disabled"
        density="compact"
        persistent-hint
        @update:model-value="updateSetting('ttsRepeatPenalty', $event)"
      />
    </template>
    <div v-for="field in visibleFields" :key="field.key">
      <ChatSettingsTextarea
        v-if="field.key === 'bannedPhrases'"
        v-model="bannedPhrasesText"
        :label="$t(field.title)"
        density="compact"
        rows="3"
        auto-grow
        :placeholder="$t('bannedPhrasesPlaceholder')"
        :hint="$t('bannedPhrasesHint')"
        persistent-hint
        :disabled="!!disabled"
      />
      <ChatSettingsNumberInput
        v-else
        :model-value="settings[field.key]"
        :label="$t(field.title)"
        :hint="
          field.key === 'maxTokens' && purpose === 'TTS'
            ? $t('ttsMaxTokensHint')
            : undefined
        "
        :precision="field.precision"
        :step="field.step"
        :min="field.min"
        type="number"
        density="compact"
        :disabled="!!disabled"
        @update:model-value="updateSetting(field.key, $event)"
      />
    </div>
    <TtsDescriptionRulesDialog
      v-if="purpose === 'TTS'"
      :model-id="modelId"
      :disabled="!!disabled"
    />
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { getMaxSpeechContexts } from '@/utils/frontend-config'
  import type { ChatSettings } from '@/types'
  import type { ChatParams, ModelPurpose } from '@/domain'
  import {
    DEFAULT_PARLER_PLAY_STEPS,
    DEFAULT_TTS_CONCURRENT_CONTEXTS,
  } from '@/types'
  import ChatSettingsNumberInput from './ChatSettingsNumberInput.vue'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'
  import TtsDescriptionRulesDialog from './TtsDescriptionRulesDialog.vue'

  const maxSpeechContexts = computed(getMaxSpeechContexts)
  const settings = defineModel<ChatParams>('settings', { required: true })
  const props = defineProps<{
    modelId: number
    purpose: ModelPurpose
    disabled?: boolean
  }>()

  type NumericSetting = Exclude<
    keyof ChatSettings,
    'scratchPad' | 'bannedPhrases'
  >
  type GenerationField =
    | {
        key: NumericSetting
        title: string
        precision?: number | null
        step?: number
        min?: number
      }
    | { key: 'bannedPhrases'; title: string }

  const generationFields: GenerationField[] = [
    { key: 'dryAllowedLength', title: 'dryAllowedLengthTitle' },
    { key: 'dryBase', title: 'dryBaseTitle', precision: null, step: 0.01 },
    {
      key: 'dryMultiplier',
      title: 'dryMultiplierTitle',
      precision: null,
      step: 0.01,
    },
    { key: 'dryPenaltyLastN', title: 'dryPenaltyLastNTitle' },
    {
      key: 'dynamicTemperature',
      title: 'dynamicTemperatureTitle',
      precision: null,
      step: 0.01,
    },
    {
      key: 'freqPenalty',
      title: 'freqPenaltyTitle',
      precision: null,
      step: 0.01,
    },
    { key: 'minP', title: 'minPTitle', precision: null, step: 0.01 },
    { key: 'topK', title: 'topKTitle', min: 1, precision: 0, step: 1 },
    { key: 'bannedPhrases', title: 'bannedPhrasesTitle' },
    { key: 'penaltyLastN', title: 'penaltyLastNTitle' },
    {
      key: 'presencePenalty',
      title: 'presencePenaltyTitle',
      precision: null,
      step: 0.01,
    },
    {
      key: 'repeatPenalty',
      title: 'repeatPenaltyTitle',
      precision: null,
      step: 0.01,
    },
    { key: 'rngSeed', title: 'rngSeedTitle' },
    {
      key: 'temperature',
      title: 'temperatureTitle',
      precision: null,
      step: 0.01,
    },
    { key: 'contextSize', title: 'contextSizeTitle', min: 1 },
    { key: 'batchSize', title: 'batchSizeTitle', min: 1 },
    { key: 'uBatchSize', title: 'uBatchSizeTitle', min: 1 },
    { key: 'maxTokens', title: 'maxTokensTitle', min: 0 },
    { key: 'softLimit', title: 'softLimitTitle' },
    {
      key: 'softLimitPenalty',
      title: 'softLimitPenaltyTitle',
      precision: null,
      step: 0.1,
    },
  ]

  const visibleFields = computed(() => {
    const contextFields = ['contextSize', 'batchSize', 'uBatchSize']
    if (props.purpose === 'CHAT') return generationFields
    const supported =
      props.purpose === 'TTS'
        ? [
            ...contextFields,
            'maxTokens',
            'temperature',
            'minP',
            'topK',
            'rngSeed',
          ]
        : contextFields
    return generationFields.filter(({ key }) => supported.includes(key))
  })

  const streamGeneration = computed({
    get: () => settings.value.streamGeneration ?? false,
    set: (value) => updateSetting('streamGeneration', value),
  })
  const DEFAULT_GPU_MEMORY_TARGET_MIB = 4096
  const capacityMode = computed({
    get: () => (settings.value.gpuMemoryBudgetMiB == null ? 'count' : 'memory'),
    set: (value) => {
      settings.value = {
        ...settings.value,
        gpuMemoryBudgetMiB:
          value === 'memory' ? DEFAULT_GPU_MEMORY_TARGET_MIB : null,
      }
    },
  })
  const playSteps = computed({
    get: () => settings.value.playSteps ?? DEFAULT_PARLER_PLAY_STEPS,
    set: (value: number) => updateSetting('playSteps', value),
  })
  const stride = computed({
    get: () => settings.value.stride ?? null,
    set: (value: number | null) => updateSetting('stride', value),
  })

  const bannedPhrasesText = computed({
    get: () => settings.value.bannedPhrases.join('\n'),
    set: (value: string) => {
      updateSetting(
        'bannedPhrases',
        value
          .split('\n')
          .map((phrase) => phrase.trim())
          .filter(Boolean),
      )
    },
  })

  function updateSetting<K extends keyof ChatParams>(
    key: K,
    value: ChatParams[K],
  ) {
    settings.value = { ...settings.value, [key]: value }
  }
</script>

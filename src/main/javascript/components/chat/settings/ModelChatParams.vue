<template>
  <div>
    <ChatSettingsTextarea
      v-if="purpose === 'FLUX_PUP'"
      :model-value="settings.systemMessage ?? ''"
      :label="$t('systemMessageTitle')"
      :disabled="!!disabled"
      density="compact"
      rows="3"
      auto-grow
      @update:model-value="updateSetting('systemMessage', $event)"
    />
    <template v-if="purpose === 'SUMMARY'">
      <ChatSettingsTextarea
        :model-value="settings.systemMessage ?? ''"
        :label="$t('summaryPromptTitle')"
        :placeholder="$t('defaultSummaryPrompt')"
        :hint="
          $t('summaryPromptHint', { placeholder: pastSummariesPlaceholder })
        "
        :disabled="!!disabled"
        density="compact"
        rows="3"
        auto-grow
        persistent-hint
        @update:model-value="updateSetting('systemMessage', $event)"
      />
      <ChatSettingsTextarea
        :model-value="summaryParams.lastUserMessage ?? ''"
        :label="$t('summaryLastUserMessageTitle')"
        :hint="
          $t('summaryPromptHint', { placeholder: pastSummariesPlaceholder })
        "
        persistent-hint
        :disabled="!!disabled"
        density="compact"
        rows="3"
        auto-grow
        @update:model-value="updateSummaryParam('lastUserMessage', $event)"
      />
      <v-select
        :model-value="summaryParams.role"
        :label="$t('summaryRoleTitle')"
        :items="['user', 'assistant', 'system']"
        :item-title="(role) => $t(`summaryRole_${role}`)"
        :disabled="!!disabled"
        density="compact"
        @update:model-value="updateSummaryParam('role', $event)"
      />
      <v-checkbox
        :model-value="summaryParams.includePrevious"
        :label="$t('summaryIncludePrevious')"
        :disabled="!!disabled"
        density="compact"
        @update:model-value="
          updateSummaryParam('includePrevious', $event === true)
        "
      />
      <ChatSettingsNumberInput
        :model-value="summaryParams.triggerPercent"
        :label="$t('summaryTriggerPercent')"
        :min="1"
        :max="100"
        :precision="0"
        suffix="%"
        density="compact"
        :disabled="!!disabled"
        @update:model-value="updateSummaryParam('triggerPercent', $event)"
      />
      <ChatSettingsNumberInput
        :model-value="summaryParams.batchPercent"
        :label="$t('summaryBatchPercent')"
        :min="1"
        :max="100"
        :precision="0"
        suffix="%"
        density="compact"
        :disabled="!!disabled"
        @update:model-value="updateSummaryParam('batchPercent', $event)"
      />
    </template>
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
              size: $n(settings.contextSize),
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
  import type {
    ChatParams,
    ModelPurpose,
    SummaryParams,
    TtsParams,
  } from '@/domain'
  import { DEFAULT_PARLER_PLAY_STEPS } from '@/types'
  import ChatSettingsNumberInput from './ChatSettingsNumberInput.vue'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'
  import TtsDescriptionRulesDialog from './TtsDescriptionRulesDialog.vue'

  const maxSpeechContexts = computed(getMaxSpeechContexts)
  const settings = defineModel<ChatParams>('settings', { required: true })
  const summaryParams = defineModel<SummaryParams>('summaryParams', {
    required: true,
  })
  const ttsParams = defineModel<TtsParams>('ttsParams', { required: true })
  const pastSummariesPlaceholder = '${pastSummaries}'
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
    if (props.purpose === 'CHAT' || props.purpose === 'SUMMARY')
      return generationFields
    if (props.purpose === 'FLUX_PUP')
      return generationFields.filter(({ key }) => key !== 'bannedPhrases')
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
    get: () => ttsParams.value.playSteps ?? DEFAULT_PARLER_PLAY_STEPS,
    set: (value: number) => updateTtsParam('playSteps', value),
  })
  const stride = computed({
    get: () => ttsParams.value.stride ?? null,
    set: (value: number | null) => updateTtsParam('stride', value),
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

  function updateSummaryParam<K extends keyof SummaryParams>(
    key: K,
    value: SummaryParams[K],
  ) {
    summaryParams.value = { ...summaryParams.value, [key]: value }
  }

  function updateTtsParam<K extends keyof TtsParams>(
    key: K,
    value: TtsParams[K],
  ) {
    ttsParams.value = { ...ttsParams.value, [key]: value }
  }

  function updateSetting<K extends keyof ChatParams>(
    key: K,
    value: ChatParams[K],
  ) {
    settings.value = { ...settings.value, [key]: value }
  }
</script>

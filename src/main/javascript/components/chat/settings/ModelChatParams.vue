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
        v-else-if="field.key === 'rngSeed'"
        :model-value="settings.rngSeed === -1 ? null : settings.rngSeed"
        :label="$t(field.title)"
        :hint="$t('rngSeedHint')"
        :precision="0"
        :min="-1"
        :max="2147483647"
        persistent-hint
        clearable
        density="compact"
        :disabled="!!disabled"
        @update:model-value="updateSetting('rngSeed', $event ?? -1)"
      />
      <ChatSettingsNumberInput
        v-else
        :model-value="settings[field.key]"
        :label="
          field.key === 'maxTokens' && usesProjector
            ? $t('ttsMaxFrames')
            : $t(field.title)
        "
        :hint="
          field.key === 'maxTokens' && usesProjector
            ? $t('ttsMaxFramesHint')
            : field.key === 'maxTokens' && purpose === 'TTS'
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
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { speechEngine } from '@/utils/speech'
  import type { ChatSettings } from '@/types'
  import type { ChatParams, ModelPurpose } from '@/domain'
  import ChatSettingsNumberInput from './ChatSettingsNumberInput.vue'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'

  const settings = defineModel<ChatParams>('settings', { required: true })
  const props = defineProps<{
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

  const usesProjector = computed(() => speechEngine(props.purpose)?.projector)
  const visibleFields = computed(() => {
    const contextFields = ['contextSize', 'batchSize', 'uBatchSize']
    if (['CHAT', 'SUMMARY', 'SCENE_PROMPT'].includes(props.purpose))
      return generationFields
    if (props.purpose === 'FLUX_PUP')
      return generationFields.filter(({ key }) => key !== 'bannedPhrases')
    if (usesProjector.value)
      return generationFields.filter(({ key }) =>
        [...contextFields, 'maxTokens', 'rngSeed'].includes(key),
      )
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

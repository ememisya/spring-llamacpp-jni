<template>
  <div>
    <ChatSettingsTextarea
      :model-value="systemMessage"
      :label="$t('summaryPromptTitle')"
      :placeholder="$t('defaultSummaryPrompt')"
      :hint="$t('summaryPromptHint', { placeholder: pastSummariesPlaceholder })"
      :disabled="!!disabled"
      density="compact"
      rows="3"
      auto-grow
      persistent-hint
      @update:model-value="systemMessage = $event"
    />
    <ChatSettingsTextarea
      :model-value="summaryParams.lastUserMessage ?? ''"
      :label="$t('summaryLastUserMessageTitle')"
      :hint="$t('summaryPromptHint', { placeholder: pastSummariesPlaceholder })"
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
  </div>
</template>

<script setup lang="ts">
  import type { SummaryParams } from '@/domain'
  import ChatSettingsNumberInput from './ChatSettingsNumberInput.vue'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'

  const systemMessage = defineModel<string>('systemMessage', { required: true })
  const summaryParams = defineModel<SummaryParams>('params', { required: true })
  const pastSummariesPlaceholder = '${pastSummaries}'
  defineProps<{ disabled?: boolean }>()

  function updateSummaryParam<K extends keyof SummaryParams>(
    key: K,
    value: SummaryParams[K],
  ) {
    summaryParams.value = { ...summaryParams.value, [key]: value }
  }
</script>

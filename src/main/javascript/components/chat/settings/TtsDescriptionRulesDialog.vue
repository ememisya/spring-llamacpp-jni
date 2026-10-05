<template>
  <OrderedRulesDialog
    :title="t('ttsDescriptionRulesTitle')"
    prominent
    :disabled="!!disabled"
    :load-failed="t('ttsDescriptionRulesLoadFailed')"
    :save-failed="t('ttsDescriptionRulesSaveFailed')"
    :create-rule="createRule"
    :is-complete="isCompleteTtsDescriptionRule"
    :read-rules="() => getTtsDescriptionRules(modelId)"
    :save-rules="(operations) => patchTtsDescriptionRules(modelId, operations)"
  >
    <template #help>
      <p class="text-body-2 mb-4">{{ t('ttsDescriptionRulesHelp') }}</p>
    </template>
    <template
      #rule="{
        rule,
        position,
        total,
        disabled: editingDisabled,
        move,
        remove,
        update,
      }"
    >
      <OrderedRuleCard
        :position="position"
        :total="total"
        :disabled="editingDisabled"
        @move="move"
        @remove="remove"
      >
        <EmotionConditionsEditor
          :model-value="rule.emotions"
          :disabled="editingDisabled"
          @update:model-value="update({ ...rule, emotions: $event })"
        />
        <ChatSettingsTextarea
          :model-value="rule.description"
          :label="t('ttsDescriptionTitle')"
          :error-messages="
            hasSpeechDescription(rule.description)
              ? null
              : t('ttsDescriptionRequired')
          "
          :disabled="editingDisabled"
          class="mt-4"
          rows="2"
          auto-grow
          hide-details="auto"
          @update:model-value="update({ ...rule, description: $event })"
        />
      </OrderedRuleCard>
    </template>
  </OrderedRulesDialog>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import {
    getTtsDescriptionRules,
    patchTtsDescriptionRules,
  } from '@/api/model-entry'
  import type { TtsDescriptionRuleSettings } from '@/model'
  import {
    emptyEmotionCondition,
    hasSpeechDescription,
    isCompleteTtsDescriptionRule,
  } from '@/utils/chat-flow'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'
  import EmotionConditionsEditor from './EmotionConditionsEditor.vue'
  import OrderedRuleCard from './OrderedRuleCard.vue'
  import OrderedRulesDialog from './OrderedRulesDialog.vue'

  defineProps<{ modelId: number; disabled?: boolean }>()
  const { t } = useI18n()

  function createRule(): TtsDescriptionRuleSettings {
    return { description: '', emotions: [emptyEmotionCondition()] }
  }
</script>

<template>
  <OrderedRulesDialog
    :title="t('chatFlowTitle')"
    :disabled="!!disabled"
    :load-failed="t('chatFlowLoadFailed')"
    :save-failed="t('chatFlowSaveFailed')"
    :create-rule="createRule"
    :is-complete="isCompleteChatFlowRule"
    :read-rules="getChatFlow"
    :save-rules="patchChatFlow"
  >
    <template #help>
      <p class="text-body-2 mb-2">{{ t('chatFlowHelp') }}</p>
      <p class="text-body-2 mb-4">{{ t('chatFlowLogicHelp') }}</p>
    </template>
    <template
      #rule="{
        rule,
        position,
        total,
        disabled: editingDisabled,
        update,
        move,
        remove,
      }"
    >
      <ChatFlowRuleEditor
        :model-value="rule"
        :models="models"
        :position="position"
        :total="total"
        :disabled="editingDisabled"
        @update:model-value="update"
        @move="move"
        @remove="remove"
      />
    </template>
  </OrderedRulesDialog>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import ChatFlowRuleEditor from './ChatFlowRuleEditor.vue'
  import OrderedRulesDialog from './OrderedRulesDialog.vue'
  import { getChatFlow, patchChatFlow } from '@/api/chat-flow'
  import type { ModelEntry } from '@/domain'
  import type { ChatFlowRuleSettings } from '@/model'
  import {
    emptyEmotionCondition,
    isCompleteChatFlowRule,
  } from '@/utils/chat-flow'

  defineProps<{
    models: ModelEntry[]
    disabled?: boolean
  }>()
  const { t } = useI18n()

  function createRule(): ChatFlowRuleSettings {
    return {
      id: null,
      previousModels: [],
      emotions: [emptyEmotionCondition()],
      targetModelId: null,
    }
  }
</script>

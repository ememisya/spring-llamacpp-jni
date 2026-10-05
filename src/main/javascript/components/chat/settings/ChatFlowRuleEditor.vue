<template>
  <OrderedRuleCard
    :position="position"
    :total="total"
    :disabled="!!disabled"
    @move="emit('move', $event)"
    @remove="emit('remove')"
  >
    <v-select
      v-model="previousModelIds"
      :items="modelOptions(...previousModelIds)"
      :label="t('chatFlowPreviousModel')"
      :placeholder="t('chatFlowAnyModel')"
      :menu-props="menuProps"
      :disabled="!!disabled"
      item-title="label"
      item-value="id"
      multiple
      chips
      closable-chips
      persistent-placeholder
      density="compact"
      hide-details
    />

    <v-divider class="my-3" />
    <EmotionConditionsEditor
      :model-value="rule.emotions"
      :disabled="!!disabled"
      @update:model-value="rule = { ...rule, emotions: $event }"
    />

    <v-select
      :model-value="rule.targetModelId"
      :items="modelOptions(rule.targetModelId)"
      :label="t('chatFlowSwitchTo')"
      :error-messages="
        rule.targetModelId === null ? t('chatFlowTargetRequired') : null
      "
      :menu-props="menuProps"
      :disabled="!!disabled"
      item-title="label"
      item-value="id"
      density="compact"
      hide-details="auto"
      class="mt-4"
      @update:model-value="rule = { ...rule, targetModelId: $event }"
    />
  </OrderedRuleCard>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ModelEntry } from '@/domain'
  import type { ChatFlowRuleSettings } from '@/model'
  import EmotionConditionsEditor from './EmotionConditionsEditor.vue'
  import OrderedRuleCard from './OrderedRuleCard.vue'

  const props = defineProps<{
    models: ModelEntry[]
    position: number
    total: number
    disabled?: boolean
  }>()
  const rule = defineModel<ChatFlowRuleSettings>({ required: true })
  const emit = defineEmits<{
    move: [direction: -1 | 1]
    remove: []
  }>()

  const { t } = useI18n()
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const previousModelIds = computed<number[]>({
    get: () => [...new Set(rule.value.previousModels)],
    set: (ids) => {
      rule.value = {
        ...rule.value,
        previousModels: ids,
      }
    },
  })

  function modelOptions(...ids: (number | null)[]) {
    const unavailable = ids.filter(
      (id): id is number =>
        id !== null && !props.models.some((model) => model.id === id),
    )
    return [
      ...props.models,
      ...unavailable.map((id) => ({
        id,
        label: t('chatFlowUnavailableModel', { id }),
      })),
    ]
  }
</script>

<template>
  <div class="d-flex align-center flex-wrap ga-2 mb-2">
    <h4 class="text-body-2 font-weight-medium">
      {{ t('chatFlowEmotionConditions') }}
    </h4>
    <v-spacer />
    <v-btn
      size="small"
      variant="text"
      type="button"
      prepend-icon="mdi-plus"
      :disabled="!!disabled"
      @click="conditions = [...conditions, emptyEmotionCondition()]"
    >
      {{ t('chatFlowAddEmotion') }}
    </v-btn>
  </div>
  <p v-if="!conditions.length" class="text-error text-caption" role="alert">
    {{ t('chatFlowConditionRequired') }}
  </p>
  <div
    v-for="(condition, index) in conditions"
    :key="index"
    class="condition-row mb-2"
  >
    <v-select
      v-if="index > 0"
      :model-value="condition.join"
      :items="joins"
      :label="t('chatFlowJoin')"
      :menu-props="menuProps"
      :disabled="!!disabled"
      density="compact"
      hide-details
      class="join-field"
      @update:model-value="update(index, { join: $event })"
    />
    <v-select
      :model-value="condition.category"
      :items="emotions"
      :label="t('chatFlowEmotion')"
      :error-messages="
        condition.category === null ? t('chatFlowEmotionRequired') : null
      "
      :menu-props="menuProps"
      :disabled="!!disabled"
      density="compact"
      hide-details="auto"
      class="name-field"
      @update:model-value="update(index, { category: $event })"
    />
    <v-select
      :model-value="condition.operator"
      :items="operators"
      :label="t('chatFlowComparison')"
      :menu-props="menuProps"
      :disabled="!!disabled"
      density="compact"
      hide-details
      class="join-field"
      @update:model-value="update(index, { operator: $event })"
    />
    <v-text-field
      :model-value="condition.threshold"
      :label="t('chatFlowThreshold')"
      :error-messages="thresholdError(condition.threshold)"
      :disabled="!!disabled"
      type="number"
      min="0"
      max="100"
      step="0.1"
      suffix="%"
      density="compact"
      hide-details="auto"
      class="score-field"
      @change="commitThreshold(index, $event)"
    />
    <v-btn
      icon="mdi-close"
      size="small"
      variant="text"
      type="button"
      :title="t('chatFlowRemoveCondition')"
      :aria-label="t('chatFlowRemoveCondition')"
      :disabled="!!disabled || conditions.length === 1"
      @click="conditions = conditions.filter((_, current) => current !== index)"
    />
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { GO_EMOTION_CATEGORIES } from '@/types'
  import type { ChatFlowEmotionConditionSettings } from '@/model'
  import {
    emptyEmotionCondition,
    isValidEmotionThreshold,
  } from '@/utils/chat-flow'

  defineProps<{ disabled?: boolean }>()
  const conditions = defineModel<ChatFlowEmotionConditionSettings[]>({
    required: true,
  })
  const { t } = useI18n()
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const joins = computed(() => [
    { title: t('chatFlowAnd'), value: 'AND' },
    { title: t('chatFlowOr'), value: 'OR' },
  ])
  const operators = [
    { title: '>', value: 'GT' },
    { title: '=', value: 'EQ' },
    { title: '<', value: 'LT' },
    { title: '≥', value: 'GTE' },
    { title: '≤', value: 'LTE' },
  ]
  const emotions = GO_EMOTION_CATEGORIES.map((category) => ({
    title: category.charAt(0).toUpperCase() + category.slice(1),
    value: category,
  }))

  function thresholdError(threshold: number | null): string | null {
    if (threshold === null) return t('chatFlowThresholdRequired')
    return isValidEmotionThreshold(threshold)
      ? null
      : t('chatFlowThresholdRange')
  }

  function commitThreshold(index: number, event: Event) {
    const value = (event.target as HTMLInputElement).value.trim()
    update(index, { threshold: value ? Number(value) : null })
  }

  function update(
    index: number,
    changes: Partial<ChatFlowEmotionConditionSettings>,
  ) {
    conditions.value = conditions.value.map((condition, current) =>
      current === index ? { ...condition, ...changes } : condition,
    )
  }
</script>

<style scoped>
  .condition-row {
    display: flex;
    flex-wrap: wrap;
    align-items: flex-start;
    gap: 8px;
  }

  .join-field {
    flex: 0 1 100px;
  }

  .score-field {
    flex: 0 1 112px;
  }

  .name-field {
    flex: 1 1 176px;
  }
</style>

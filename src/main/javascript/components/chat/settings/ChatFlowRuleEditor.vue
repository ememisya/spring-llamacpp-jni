<template>
  <v-card variant="outlined" class="pa-4">
    <div class="d-flex align-center mb-4">
      <h3 class="text-subtitle-1">
        {{ t('chatFlowRuleNumber', { position }) }}
      </h3>
      <v-spacer />
      <v-btn
        icon="mdi-arrow-up"
        size="small"
        variant="text"
        :title="t('chatFlowMoveUp')"
        :aria-label="t('chatFlowMoveUp')"
        :disabled="disabled || position === 1"
        @click="emit('move', -1)"
      />
      <v-btn
        icon="mdi-arrow-down"
        size="small"
        variant="text"
        :title="t('chatFlowMoveDown')"
        :aria-label="t('chatFlowMoveDown')"
        :disabled="disabled || position === total"
        @click="emit('move', 1)"
      />
      <v-btn
        icon="mdi-delete-outline"
        size="small"
        variant="text"
        :title="t('chatFlowRemoveRule')"
        :aria-label="t('chatFlowRemoveRule')"
        :disabled="disabled"
        @click="emit('remove')"
      />
    </div>

    <v-select
      v-model="previousModelIds"
      :items="modelOptions(...previousModelIds)"
      :label="t('chatFlowPreviousModel')"
      :placeholder="t('chatFlowAnyModel')"
      :menu-props="menuProps"
      :disabled="disabled"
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
    <div class="d-flex align-center flex-wrap ga-2 mb-2">
      <h4 class="text-body-2 font-weight-medium">
        {{ t('chatFlowEmotionConditions') }}
      </h4>
      <v-spacer />
      <v-btn
        size="small"
        variant="text"
        prepend-icon="mdi-plus"
        :disabled="disabled"
        @click="addEmotion"
      >
        {{ t('chatFlowAddEmotion') }}
      </v-btn>
    </div>
    <div
      v-for="(condition, index) in rule.emotions"
      :key="index"
      class="condition-row mb-2"
    >
      <v-select
        v-if="index > 0"
        v-model="condition.join"
        :items="joins"
        :label="t('chatFlowJoin')"
        :menu-props="menuProps"
        :disabled="disabled"
        density="compact"
        hide-details
        class="join-field"
      />
      <v-select
        v-model="condition.category"
        :items="emotions"
        :label="t('chatFlowEmotion')"
        :menu-props="menuProps"
        :disabled="disabled"
        density="compact"
        hide-details
        class="name-field"
      />
      <v-select
        v-model="condition.operator"
        :items="operators"
        :label="t('chatFlowComparison')"
        :menu-props="menuProps"
        :disabled="disabled"
        density="compact"
        hide-details
        class="join-field"
      />
      <v-text-field
        v-model.number="condition.threshold"
        :label="t('chatFlowThreshold')"
        :disabled="disabled"
        type="number"
        min="0"
        max="100"
        step="0.1"
        suffix="%"
        density="compact"
        hide-details
        class="score-field"
      />
      <v-btn
        icon="mdi-close"
        size="small"
        variant="text"
        :title="t('chatFlowRemoveCondition')"
        :aria-label="t('chatFlowRemoveCondition')"
        :disabled="disabled || rule.emotions.length === 1"
        @click="rule.emotions.splice(index, 1)"
      />
    </div>

    <v-select
      v-model="rule.targetModelId"
      :items="modelOptions(rule.targetModelId)"
      :label="t('chatFlowSwitchTo')"
      :menu-props="menuProps"
      :disabled="disabled"
      item-title="label"
      item-value="id"
      density="compact"
      hide-details
      class="mt-4"
    />
  </v-card>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import {
    GO_EMOTION_CATEGORIES,
    type ChatFlowRule,
    type ModelEntry,
  } from '@/types'

  const props = defineProps<{
    models: ModelEntry[]
    position: number
    total: number
    disabled?: boolean
  }>()
  const rule = defineModel<ChatFlowRule>({ required: true })
  const emit = defineEmits<{
    move: [direction: -1 | 1]
    remove: []
  }>()

  const { t } = useI18n()
  const menuProps = { contentClass: 'drawer-model-menu' }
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

  const previousModelIds = computed<number[]>({
    get: () => [
      ...new Set(rule.value.previousModels.map(({ modelId }) => modelId)),
    ],
    set: (ids) => {
      rule.value.previousModels = ids.map((modelId) => ({
        modelId,
        join: 'OR',
      }))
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

  function addEmotion() {
    rule.value.emotions.push({
      category: null,
      operator: 'GT',
      threshold: null,
      join: 'AND',
    })
  }
</script>

<style scoped>
  .condition-row {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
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

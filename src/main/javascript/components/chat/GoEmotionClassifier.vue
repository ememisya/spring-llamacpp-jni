<template>
  <v-card
    class="pa-1 emotion-card"
    :class="compact ? 'emotion-card--compact' : 'my-2'"
    variant="outlined"
    density="compact"
  >
    <div class="emotions-grid">
      <div
        v-for="[key, val] in scores"
        :key="key"
        class="emotion-item"
        :title="compact ? undefined : `${key}: ${formatScore(val)}`"
      >
        <span class="label text-truncate d-inline-block">{{
          String(key)
        }}</span>
        <span v-if="compact" class="score">{{ formatScore(val) }}</span>
        <div v-else class="track">
          <div class="fill" :style="{ width: `${Number(val)}%` }"></div>
        </div>
      </div>
    </div>
  </v-card>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import type { GoEmotionClassifier } from '@/types'
  import { isFiniteNumber } from '@/utils/json'

  const props = defineProps<{
    emotion: GoEmotionClassifier
    compact?: boolean
  }>()

  const scores = computed(() =>
    Object.entries(props.emotion).filter((entry): entry is [string, number] =>
      isFiniteNumber(entry[1]),
    ),
  )

  function formatScore(value: number): string {
    return `${value.toFixed(1)}%`
  }
</script>

<style scoped lang="scss">
  .emotion-card {
    font-size: 10px;
    background: rgba(var(--v-theme-surface), 0.5) !important;
  }

  .emotions-grid {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 2px 4px;
  }

  .emotion-item {
    display: flex;
    flex-direction: column;
  }

  .label {
    word-break: break-all !important;
    clear: both;
    font-size: 9px;
    line-height: 1;
    color: rgba(var(--v-theme-on-surface), 0.7);
    text-transform: lowercase;
    white-space: nowrap;
  }

  .track {
    height: 3px;
    background: rgba(var(--v-theme-on-surface), 0.1);
    border-radius: 1px;
    margin-top: 1px;
  }

  .fill {
    height: 100%;
    background: rgb(var(--v-theme-primary));
  }

  .emotion-card--compact {
    .emotions-grid {
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 2px 10px;
    }

    .emotion-item {
      flex-direction: row;
      justify-content: space-between;
      align-items: center;
      gap: 4px;
    }

    .score {
      font-variant-numeric: tabular-nums;
    }
  }
</style>

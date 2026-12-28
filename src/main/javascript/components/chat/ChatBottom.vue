<template>
  <v-card
    class="chat-bottom flex-grow-1"
    :class="{ expanded }"
    @touchstart.passive="onTouchStart"
    @touchend.passive="onTouchEnd"
    @touchcancel="cancelSwipe"
  >
    <slot name="prepend" />
    <v-btn
      class="usage-toggle"
      variant="text"
      :icon="expanded ? 'mdi-chevron-right' : 'mdi-chevron-left'"
      :aria-label="$t(expanded ? 'hideUsage' : 'showUsage')"
      :title="$t(expanded ? 'hideUsage' : 'showUsage')"
      aria-controls="chat-stats"
      :aria-expanded="expanded"
      @click="expanded = !expanded"
    />
    <div v-show="expanded" id="chat-stats" class="chat-stats">
      <slot name="append" />
      <v-tooltip :text="messagesLength + ' ' + $t('messagesLengthMessage')">
        <template #activator="{ props }">
          <v-progress-linear
            v-bind="props"
            :model-value="currentTokens"
            :max="maxTokens"
            :indeterminate="!currentTokens || currentTokens <= 0"
            height="30"
            class="context-progress"
            color="primary"
          >
            <template #default="{ value }">
              {{ $t('contextProgressTitle') }} {{ Math.ceil(value) }}%
            </template>
          </v-progress-linear>
        </template>
      </v-tooltip>
    </div>
  </v-card>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { useHorizontalSwipe } from '@/composables/useSwipeRight'
  const expanded = ref(false)
  const { onTouchStart, onTouchEnd, cancelSwipe } = useHorizontalSwipe(
    () => {
      expanded.value = false
    },
    42,
    () => {
      expanded.value = true
    },
  )
  defineProps<{
    messagesLength: number
    maxTokens: number
    currentTokens: number
  }>()
</script>

<style scoped>
  .chat-bottom {
    display: grid;
    min-width: 0;
    grid-template-columns: minmax(0, 1fr) 2rem;
  }

  .chat-bottom.expanded {
    grid-template-columns: minmax(0, 1fr) 2rem clamp(5.75rem, 17%, 12rem);
  }

  .usage-toggle {
    align-self: stretch;
    height: auto;
    width: 100%;
    border-radius: 0;
    touch-action: pan-y;
    min-width: 0;
  }

  .chat-stats {
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 6px;
    text-align: center;
    white-space: nowrap;
    font-variant-numeric: tabular-nums;
    font-size: 0.875rem;
  }

  .context-progress {
    font-size: 0.6875rem;
  }
</style>

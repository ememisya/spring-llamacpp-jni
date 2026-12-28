<template>
  <v-card class="chat-bottom flex-grow-1" :class="{ expanded }">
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

  const expanded = ref(false)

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
    grid-template-columns: minmax(0, 1fr) 1rem;
  }

  .chat-bottom.expanded {
    grid-template-columns: minmax(0, 1fr) 1rem clamp(2.875rem, 8.5%, 6rem);
  }

  .usage-toggle {
    align-self: stretch;
    height: auto;
    width: 100%;
    font-size: 0.75rem;
    border-radius: 0;
    min-width: 0;
  }

  .chat-stats {
    container-type: inline-size;
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 6px;
    text-align: center;
    font-variant-numeric: tabular-nums;
    font-size: 0.875rem;
  }

  .context-progress {
    font-size: 0.6875rem;
    line-height: 1.2;
    white-space: normal;
  }
</style>

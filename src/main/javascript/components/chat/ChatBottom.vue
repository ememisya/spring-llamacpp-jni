<template>
  <v-card class="chat-bottom flex-grow-1">
    <slot name="prepend" />
    <div class="chat-stats">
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
  defineProps<{
    messagesLength: number
    maxTokens: number
    currentTokens: number
  }>()
</script>

<style scoped>
  .chat-bottom {
    display: grid;
    grid-template-columns: minmax(0, 1fr) max(5.5rem, 16.667%);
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

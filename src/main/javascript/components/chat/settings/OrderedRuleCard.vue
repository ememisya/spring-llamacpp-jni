<template>
  <v-card variant="outlined" class="pa-4">
    <div class="d-flex align-center mb-4">
      <h3 class="text-subtitle-1">
        {{ $t('chatFlowRuleNumber', { position }) }}
      </h3>
      <v-spacer />
      <v-btn
        icon="mdi-arrow-up"
        size="small"
        variant="text"
        type="button"
        :title="$t('chatFlowMoveUp')"
        :aria-label="$t('chatFlowMoveUp')"
        :disabled="disabled || position === 1"
        @click="emit('move', -1)"
      />
      <v-btn
        icon="mdi-arrow-down"
        size="small"
        variant="text"
        type="button"
        :title="$t('chatFlowMoveDown')"
        :aria-label="$t('chatFlowMoveDown')"
        :disabled="disabled || position === total"
        @click="emit('move', 1)"
      />
      <v-btn
        icon="mdi-delete-outline"
        size="small"
        variant="text"
        type="button"
        :title="$t('chatFlowRemoveRule')"
        :aria-label="$t('chatFlowRemoveRule')"
        :disabled="!!disabled"
        @click="emit('remove')"
      />
    </div>
    <slot />
  </v-card>
</template>

<script setup lang="ts">
  defineProps<{ position: number; total: number; disabled?: boolean }>()
  const emit = defineEmits<{ move: [direction: -1 | 1]; remove: [] }>()
</script>

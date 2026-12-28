<template>
  <v-dialog model-value persistent max-width="520">
    <v-card :title="t('speechMemoryTitle')">
      <v-card-text>
        <p>{{ t('speechMemoryDetails', speechMemory) }}</p>
        <v-number-input
          v-model="value"
          class="mt-4"
          :label="t('concurrentContextsTitle')"
          :min="1"
          :max="speechMemory.contexts - 1"
          :precision="0"
          :disabled="speechMemory.saving"
        />
        <v-alert v-if="speechMemory.error" type="error" density="compact">
          {{ speechMemory.error }}
        </v-alert>
      </v-card-text>
      <v-card-actions class="flex-wrap justify-end">
        <v-btn @click="emit('cancel')">{{ t('cancelSpeechTurn') }}</v-btn>
        <v-btn
          color="primary"
          :disabled="!canRetrySpeech"
          :loading="speechMemory.saving"
          @click="retry"
        >
          {{ t('retrySpeech') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { ref, computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  const props = defineProps<{
    speechMemory: {
      model: string
      contexts: number
      saving: boolean
      error?: string
    }
  }>()
  const emit = defineEmits<{ cancel: []; retry: [count: number] }>()
  const { t } = useI18n()
  const value = ref<number | null>(
    Math.max(1, Math.floor(props.speechMemory.contexts / 2)),
  )
  const canRetrySpeech = computed(
    () =>
      !props.speechMemory.saving &&
      value.value != null &&
      Number.isInteger(value.value) &&
      value.value >= 1 &&
      value.value < props.speechMemory.contexts,
  )
  function retry() {
    if (canRetrySpeech.value && value.value !== null) emit('retry', value.value)
  }
</script>

<template>
  <v-dialog model-value persistent max-width="520">
    <v-card :title="t('encoderContextTitle')">
      <v-card-text>
        <p>{{ t('encoderContextDetails', { ...encoderLimit }) }}</p>
        <p class="mt-2">{{ t('encoderContextTruncateHint') }}</p>
        <p v-if="!canGrowEncoderContext" class="mt-2">
          {{ t('encoderContextModelLimit', { ...encoderLimit }) }}
        </p>
        <v-alert v-if="encoderLimit.error" class="mt-3" type="error">
          {{ encoderLimit.error }}
        </v-alert>
      </v-card-text>
      <v-card-actions class="flex-wrap justify-end">
        <v-btn :disabled="encoderLimit.saving" @click="emit('choose', 'skip')">
          {{ t('cancelEncoderRequest') }}
        </v-btn>
        <v-btn
          :disabled="encoderLimit.saving"
          @click="emit('choose', 'truncate')"
        >
          {{ t('truncateEncoderInput') }}
        </v-btn>
        <v-btn
          v-if="canGrowEncoderContext"
          :loading="encoderLimit.saving"
          color="primary"
          @click="emit('choose', 'grow')"
        >
          {{ t('growEncoderContext') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { EncoderContextLimit } from '@/utils/chat-inference'

  const props = defineProps<{
    encoderLimit: EncoderContextLimit & {
      model: string
      saving: boolean
      error?: string
    }
  }>()
  const emit = defineEmits<{ choose: [choice: 'skip' | 'truncate' | 'grow'] }>()
  const { t } = useI18n()
  const canGrowEncoderContext = computed(() => {
    const limit = props.encoderLimit
    return (
      limit.modelContextSize <= 0 ||
      limit.promptTokens <= limit.modelContextSize
    )
  })
</script>

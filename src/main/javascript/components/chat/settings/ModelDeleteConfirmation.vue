<template>
  <v-card-text>
    {{ t('deleteModelEntryConfirm', { label: label }) }}
    <v-alert v-if="error" class="mt-3" type="error" density="compact">
      {{ error }}
    </v-alert>
  </v-card-text>
  <v-card-actions>
    <v-spacer />
    <v-btn :disabled="busy" @click="emit('cancel')">
      {{ t('doneButtonTitle') }}
    </v-btn>
    <v-btn
      color="error"
      :loading="busy"
      :disabled="!!disabled"
      @click="emit('confirm')"
    >
      {{ t('deleteModelEntry') }}
    </v-btn>
  </v-card-actions>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  defineProps<{
    label: string
    error: string
    busy: boolean
    disabled: boolean
  }>()
  const emit = defineEmits<{ cancel: []; confirm: [] }>()
  const { t } = useI18n()
</script>

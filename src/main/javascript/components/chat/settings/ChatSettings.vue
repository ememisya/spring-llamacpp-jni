<template>
  <v-sheet class="chat-settings">
    <v-card v-for="field in textFields" :key="field.key" class="pa-5">
      <v-card-title>{{ $t(field.title) }}</v-card-title>
      <ChatSettingsTextarea
        :model-value="settings[field.key]"
        class="sidebar-textarea"
        :placeholder="$t(field.placeholder)"
        :disabled="disabled"
        @update:model-value="updateSetting(field.key, $event)"
      />
    </v-card>
  </v-sheet>
</template>

<script setup lang="ts">
  import type { ChatTextSettings } from '@/types'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'

  const settings = defineModel<ChatTextSettings>('settings', {
    required: true,
  })
  defineProps<{ disabled?: boolean }>()

  const textFields = [
    {
      key: 'systemMessage',
      title: 'systemMessageTitle',
      placeholder: 'systemMessagePlaceholder',
    },
    {
      key: 'scratchPad',
      title: 'scratchPadTitle',
      placeholder: 'scratchPadPlaceholder',
    },
  ] as const

  function updateSetting(key: keyof ChatTextSettings, value: string) {
    settings.value = { ...settings.value, [key]: value }
  }
</script>

<style scoped>
  .chat-settings {
    align-content: normal;
  }
</style>

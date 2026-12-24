<template>
  <div>
    <ChatSettingsTextarea
      :model-value="params.systemMessage"
      :label="$t('scenePromptSystemTitle')"
      :hint="
        $t('scenePromptSystemHint', { placeholder: chatSystemPlaceholder })
      "
      persistent-hint
      :disabled="!!disabled"
      density="compact"
      rows="3"
      auto-grow
      @update:model-value="params = { ...params, systemMessage: $event }"
    />
    <ChatSettingsTextarea
      :model-value="params.imagePromptGenerationMessage"
      :label="$t('imagePromptGenerationMessageTitle')"
      :placeholder="$t('defaultImagePromptGenerationMessage')"
      :disabled="!!disabled"
      density="compact"
      rows="3"
      auto-grow
      @update:model-value="
        params = { ...params, imagePromptGenerationMessage: $event }
      "
    />
  </div>
</template>

<script setup lang="ts">
  import type { ScenePromptParams } from '@/domain'
  import ChatSettingsTextarea from './ChatSettingsTextarea.vue'

  const params = defineModel<ScenePromptParams>('params', { required: true })
  const chatSystemPlaceholder = '${chatModelSystemMessage}'
  defineProps<{ disabled?: boolean }>()
</script>

<template>
  <v-speed-dial
    v-model="actionsOpen"
    location="right"
    transition="fade-transition"
    content-class="bg-surface rounded-pill pa-1"
    :close-on-content-click="false"
  >
    <template #activator="{ props }">
      <v-btn
        v-bind="props"
        :icon="actionsOpen ? 'mdi-menu-close' : 'mdi-menu-open'"
        :aria-label="t('toolbarActionsTitle')"
        :title="t('toolbarActionsTitle')"
      />
    </template>

    <v-btn
      key="clear-chat"
      icon="mdi-delete"
      :aria-label="t('clearChatTitle')"
      :title="t('clearChatTitle')"
      @click="clearChat"
    />
    <v-btn
      key="save-state"
      icon="mdi-content-save"
      :aria-label="t('saveStateTitle')"
      :title="t('saveStateTitle')"
      :disabled="!!saveDisabled"
      @click="openSave"
    />

    <div key="audio-volume" class="d-flex">
      <AudioVolumeMenu />
    </div>

    <v-btn
      v-if="$slots['saved-states']"
      key="saved-states"
      icon="mdi-sync"
      :aria-label="t('loadStateTitle')"
      :title="t('loadStateTitle')"
      @click="openLoad"
    />

    <div key="settings" class="d-flex">
      <SettingsMenu
        :export-disabled="!!exportDisabled"
        :import-disabled="!!importDisabled"
        @close="actionsOpen = false"
        @manage-summaries="emit('manage-summaries')"
        @export-chat="emit('export-chat', $event)"
        @import-chat="emit('import-chat', $event)"
      />
    </div>
  </v-speed-dial>
  <SaveStateDialog
    v-model="saveOpen"
    :save-disabled="!!saveDisabled"
    @save-state="emit('save-state', $event)"
  />
  <LoadStateDialog v-slot="{ close }" v-model="loadOpen">
    <slot name="saved-states" :close="close" />
  </LoadStateDialog>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { TranscriptFormat } from '@/utils/transcript-download'
  import AudioVolumeMenu from './AudioVolumeMenu.vue'
  import SettingsMenu from './SettingsMenu.vue'
  import SaveStateDialog from '@/components/chat/SaveStateDialog.vue'
  import LoadStateDialog from '@/components/chat/LoadStateDialog.vue'

  defineProps<{
    saveDisabled?: boolean
    exportDisabled?: boolean
    importDisabled?: boolean
  }>()

  const emit = defineEmits<{
    'save-state': [name?: string]
    'clear-chat': []
    'manage-summaries': []
    'export-chat': [format: TranscriptFormat]
    'import-chat': [file: File]
  }>()

  const { t } = useI18n()
  const actionsOpen = ref(false)
  const saveOpen = ref(false)
  const loadOpen = ref(false)

  function openSave() {
    actionsOpen.value = false
    saveOpen.value = true
  }

  function openLoad() {
    actionsOpen.value = false
    loadOpen.value = true
  }

  function clearChat() {
    actionsOpen.value = false
    emit('clear-chat')
  }
</script>

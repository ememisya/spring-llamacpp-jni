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
      :aria-label="t('createSnapshotTitle')"
      :title="t('createSnapshotTitle')"
      :disabled="!!saveDisabled"
      @click="saveState"
    />

    <div key="audio-volume" class="d-flex">
      <v-menu :close-on-content-click="false" location="bottom end">
        <template #activator="{ props }">
          <v-btn
            v-bind="props"
            :icon="audioVolume === 0 ? 'mdi-volume-off' : 'mdi-volume-high'"
            :aria-label="t('audioVolumeTitle')"
            :title="t('audioVolumeTitle')"
          />
        </template>
        <v-card width="240" class="pa-4">
          <AudioVolumeSlider />
        </v-card>
      </v-menu>
    </div>

    <div v-if="$slots['saved-states']" key="saved-states" class="d-flex">
      <v-menu :close-on-content-click="false" location="bottom end">
        <template #activator="{ props }">
          <v-btn
            v-bind="props"
            icon="mdi-sync"
            :aria-label="t('loadStateTitle')"
            :title="t('loadStateTitle')"
          />
        </template>
        <slot name="saved-states" />
      </v-menu>
    </div>

    <div key="settings" class="d-flex">
      <v-menu
        v-model="settingsOpen"
        :close-on-content-click="false"
        location="bottom end"
      >
        <template #activator="{ props }">
          <v-btn
            v-bind="props"
            icon="mdi-cog"
            :aria-label="t('settingsTitle')"
            :title="t('settingsTitle')"
          />
        </template>
        <v-card min-width="200px" class="pa-3">
          <v-switch
            v-model="isDarkTheme"
            :label="`${t('themeTitle')}: ${t(isDarkTheme ? 'darkThemeTitle' : 'lightThemeTitle')}`"
            density="compact"
            hide-details
            class="mb-2"
          />
          <v-switch
            v-model="isPrimaryLocale"
            :label="`${t('languageTitle')}: ${t(locale === 'tr' ? 'turkishLanguageName' : 'englishLanguageName')}`"
            density="compact"
            hide-details
          />
          <v-divider class="my-2" />
          <v-btn
            block
            class="justify-start"
            variant="text"
            prepend-icon="mdi-text-box-multiple-outline"
            @click="manageSummaries"
          >
            {{ t('manageSummariesTitle') }}
          </v-btn>
          <v-menu location="bottom end">
            <template #activator="{ props: exportProps }">
              <v-btn
                v-bind="exportProps"
                block
                class="justify-start"
                variant="text"
                prepend-icon="mdi-download"
                :disabled="!!exportDisabled"
              >
                {{ t('exportChatTitle') }}
              </v-btn>
            </template>
            <v-list density="compact">
              <v-list-item title="JSON (.json)" @click="exportChat('json')" />
              <v-list-item
                :title="t('plainTextDownload')"
                @click="exportChat('txt')"
              />
            </v-list>
          </v-menu>
          <v-btn
            block
            class="justify-start"
            variant="text"
            prepend-icon="mdi-upload"
            :disabled="!!importDisabled"
            @click="chatFile?.click()"
          >
            {{ t('importChatTitle') }}
          </v-btn>
          <input
            ref="chatFile"
            hidden
            type="file"
            accept=".json,application/json"
            @change="importChat"
          />
        </v-card>
      </v-menu>
    </div>
  </v-speed-dial>
</template>

<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useTheme } from 'vuetify'
  import { useAudio } from '@/composables/useAudio'
  import type { TranscriptFormat } from '@/utils/transcript-download'
  import AudioVolumeSlider from './AudioVolumeSlider.vue'

  defineProps<{
    saveDisabled?: boolean
    exportDisabled?: boolean
    importDisabled?: boolean
  }>()

  const emit = defineEmits<{
    'save-state': []
    'clear-chat': []
    'manage-summaries': []
    'export-chat': [format: TranscriptFormat]
    'import-chat': [file: File]
  }>()

  const { locale, t } = useI18n()
  const theme = useTheme()
  const { audioVolume } = useAudio()
  const actionsOpen = ref(false)
  const settingsOpen = ref(false)
  const chatFile = ref<HTMLInputElement>()

  const isDarkTheme = computed({
    get: () => theme.global.current.value.dark,
    set: (dark) => {
      theme.change(dark ? 'dark' : 'light')
      localStorage.setItem('user-theme', theme.global.name.value)
    },
  })

  const isPrimaryLocale = computed({
    get: () => locale.value === 'tr',
    set: (primary) => {
      locale.value = primary ? 'tr' : 'en'
      document.title = t('appTitle')
      localStorage.setItem('user-locale', locale.value)
    },
  })

  function saveState() {
    actionsOpen.value = false
    emit('save-state')
  }

  function clearChat() {
    actionsOpen.value = false
    emit('clear-chat')
  }

  function manageSummaries() {
    settingsOpen.value = false
    actionsOpen.value = false
    emit('manage-summaries')
  }

  function exportChat(format: TranscriptFormat) {
    settingsOpen.value = false
    actionsOpen.value = false
    emit('export-chat', format)
  }

  function importChat(event: Event) {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) return
    input.value = ''
    settingsOpen.value = false
    actionsOpen.value = false
    emit('import-chat', file)
  }
</script>

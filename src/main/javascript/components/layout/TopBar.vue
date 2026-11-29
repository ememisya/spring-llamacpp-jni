<template>
  <v-app-bar color="teal-darken-4" class="top-bar">
    <template #image>
      <v-img :gradient="currentGradient" />
    </template>
    <template #prepend>
      <v-app-bar-nav-icon data-drawer-toggle @click.stop="toggleDrawer" />
    </template>
    <v-app-bar-title>{{ $t('appTitle') }}</v-app-bar-title>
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
        @click="emitClearChat"
      />
      <v-btn
        key="save-state"
        icon="mdi-content-save"
        :aria-label="t('saveStateTitle')"
        :title="t('saveStateTitle')"
        @click="emitPostChatParamsLog"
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

      <div key="saved-states" class="d-flex">
        <v-menu :close-on-content-click="false" location="bottom end">
          <template #activator="{ props }">
            <v-btn
              v-bind="props"
              icon="mdi-sync"
              :aria-label="t('chatParamsLogsTitle')"
              :title="t('chatParamsLogsTitle')"
            />
          </template>
          <v-card min-width="80vw" max-width="90vw" class="pa-4">
            <ChatParamsSelect
              :chat-params-log-identifier-map="chatParamsLogIdentifierMap"
              @get-chat-params-log="emitGetChatParamsLog"
              @delete-chat-params-log="emitDeleteChatParamsLog"
              @get-chat-params-logs="emitGetChatParamsLogs"
            />
          </v-card>
        </v-menu>
      </div>

      <div key="settings" class="d-flex">
        <v-menu :close-on-content-click="false" location="bottom end">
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
              @change="toggleTheme"
            />
            <v-switch
              v-model="isPrimaryLocale"
              :label="`${t('languageTitle')}: ${t(locale === 'tr' ? 'turkishLanguageName' : 'englishLanguageName')}`"
              density="compact"
              hide-details
              @change="toggleLanguage"
            />
            <v-checkbox
              v-if="t5Configured"
              :model-value="ignoreTopEmotion"
              :label="t('ignoreTopEmotionTitle')"
              density="compact"
              hide-details
              @update:model-value="updateIgnoreTopEmotion"
            />
          </v-card>
        </v-menu>
      </div>
    </v-speed-dial>
  </v-app-bar>
</template>

<script setup lang="ts">
  import { ref, computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useTheme } from 'vuetify'
  import { ChatParamsLogIdentifierMap } from '@/types'
  import type { CalendarEvent } from 'vuetify/labs/VCalendar'
  import { useAudio } from '@/composables/useAudio'
  import AudioVolumeSlider from '@/components/layout/AudioVolumeSlider.vue'

  const { locale, t } = useI18n()
  const theme = useTheme()
  const { audioVolume } = useAudio()
  const actionsOpen = ref(false)

  const isDarkTheme = ref(theme.global.current.value.dark)
  const isPrimaryLocale = ref(locale.value === 'tr')

  const currentGradient = computed(() => {
    return isDarkTheme.value
      ? 'to top right, rgba(10, 30, 45, 0.9), rgba(20, 60, 55, 0.9)'
      : 'to top right, rgba(19, 84, 122, 0.8), rgba(128, 208, 199, 0.8)'
  })

  import ChatParamsSelect from '@/components/chat/ChatParamsSelect.vue'

  const toggleLanguage = () => {
    locale.value = isPrimaryLocale.value ? 'tr' : 'en'
    document.title = t('appTitle')
    localStorage.setItem('user-locale', locale.value)
  }

  const toggleTheme = () => {
    const newTheme = isDarkTheme.value ? 'dark' : 'light'
    theme.change(newTheme)
    localStorage.setItem('user-theme', theme.global.name.value)
  }

  withDefaults(
    defineProps<{
      chatParamsLogIdentifierMap: ChatParamsLogIdentifierMap
      t5Configured?: boolean
      ignoreTopEmotion?: boolean
    }>(),
    { t5Configured: false, ignoreTopEmotion: false },
  )

  // Emits
  const emit = defineEmits<{
    (e: 'get-chat-params-log', id: number): void
    (e: 'post-chat-params-log'): void
    (e: 'delete-chat-params-log', id: number): void
    (e: 'get-chat-params-logs', year: number): void
    (e: 'clear-chat'): void
    (e: 'toggle-drawer'): void
    (e: 'update-ignore-top-emotion', value: boolean): void
  }>()

  function updateIgnoreTopEmotion(value: boolean | null) {
    emit('update-ignore-top-emotion', Boolean(value))
  }

  function toggleDrawer() {
    emit('toggle-drawer')
  }

  function emitGetChatParamsLog(selectedEvent: CalendarEvent) {
    emit('get-chat-params-log', selectedEvent?.id)
  }

  function emitDeleteChatParamsLog(selectedEvent: CalendarEvent) {
    emit('delete-chat-params-log', selectedEvent?.id)
  }

  function emitGetChatParamsLogs(year: number) {
    emit('get-chat-params-logs', year)
  }

  function emitPostChatParamsLog() {
    actionsOpen.value = false
    emit('post-chat-params-log')
  }

  function emitClearChat() {
    actionsOpen.value = false
    emit('clear-chat')
  }
</script>

<style scoped>
  .top-bar {
    align-content: normal;
  }
</style>

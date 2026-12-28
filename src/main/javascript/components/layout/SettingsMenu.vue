<template>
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
    <v-card min-width="200px" max-width="min(20rem, 94vw)" class="pa-3">
      <div
        v-if="identity"
        class="session-profile d-flex align-center ga-2 mb-2"
      >
        <v-avatar size="30" color="primary" variant="tonal">
          <img
            v-if="profile.userAvatar"
            :src="profile.userAvatar"
            alt=""
            width="30"
            height="30"
          />
          <v-icon v-else size="20">mdi-account-outline</v-icon>
        </v-avatar>
        <span class="session-name text-truncate text-body-2">{{
          identity.username
        }}</span>
      </div>
      <v-divider v-if="identity" class="mb-2" />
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
      <SessionSettings v-if="identity" />
    </v-card>
  </v-menu>
</template>

<script setup lang="ts">
  import SessionSettings from './SessionSettings.vue'
  import { identity, profile } from '@/utils/workspace'
  import { ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useAppearance } from '@/composables/useAppearance'
  import type { TranscriptFormat } from '@/utils/transcript-download'

  defineProps<{ exportDisabled: boolean; importDisabled: boolean }>()
  const emit = defineEmits<{
    'manage-summaries': []
    'export-chat': [format: TranscriptFormat]
    'import-chat': [file: File]
    close: []
  }>()
  const { locale, t } = useI18n()
  const { isDarkTheme, isPrimaryLocale } = useAppearance()
  const settingsOpen = ref(false)
  const chatFile = ref<HTMLInputElement>()

  function close() {
    settingsOpen.value = false
    emit('close')
  }

  function manageSummaries() {
    close()
    emit('manage-summaries')
  }

  function exportChat(format: TranscriptFormat) {
    close()
    emit('export-chat', format)
  }

  function importChat(event: Event) {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) return
    input.value = ''
    close()
    emit('import-chat', file)
  }
</script>

<template>
  <div class="d-flex flex-grow-1 align-center justify-center pa-5">
    <v-card
      max-width="400"
      width="100%"
      rounded="lg"
      class="pa-6"
      border
      elevation="1"
    >
      <div class="d-flex align-center ga-3 mb-5">
        <v-icon color="primary" size="32">mdi-forum-outline</v-icon>
        <h1 class="text-h6">{{ t('startSession') }}</h1>
      </div>
      <form @submit.prevent="start">
        <v-text-field
          v-model="username"
          :label="t('username')"
          maxlength="48"
          autocomplete="username"
          autofocus
          variant="outlined"
          density="comfortable"
          hide-details
        />
        <p class="text-body-2 text-medium-emphasis my-4">
          {{ t('sessionNotice') }}
        </p>
        <v-alert
          v-if="sessionFailed"
          class="mb-4"
          type="error"
          density="compact"
          >{{ t('startSessionFailed') }}</v-alert
        >
        <v-btn
          block
          type="submit"
          color="primary"
          :loading="checking"
          :disabled="!username.trim()"
          append-icon="mdi-arrow-right"
          >{{ t('continueSession') }}</v-btn
        >
      </form>
    </v-card>
  </div>
</template>
<script setup lang="ts">
  import { ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import {
    checking,
    enterSession,
    sessionFailed,
  } from '@/composables/useSession'
  const { t } = useI18n()
  const username = ref('')
  function start() {
    if (username.value.trim()) void enterSession(username.value.trim())
  }
</script>

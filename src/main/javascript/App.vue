<template>
  <v-layout>
    <v-main class="d-flex flex-column fill-height">
      <GlobalSnackbar />
      <router-view v-if="ready" />
      <div
        v-else-if="restoring"
        class="d-flex flex-grow-1 align-center justify-center"
      >
        <v-progress-circular
          color="primary"
          indeterminate
          :aria-label="$t('startSession')"
        />
      </div>
      <SessionGate v-else />
    </v-main>
  </v-layout>
</template>

<script setup lang="ts">
  import request from './utils/request'
  import { identity, type Identity } from './utils/workspace'
  import { onMounted, onBeforeUnmount, ref } from 'vue'
  import SessionGate from './components/layout/SessionGate.vue'
  import { ready, enterSession, leaveSession } from './composables/useSession'
  import GlobalSnackbar from '@/components/GlobalSnackbar.vue'

  async function checkSession() {
    if (!ready.value || document.hidden) return
    try {
      const { data } = await request.get<Identity | null>('session', {
        timeout: 5000,
      })
      if (data?.id !== identity.value?.id) leaveSession()
    } catch {
      // A network outage alone does not end a session.
    }
  }
  const restoring = ref(true)
  let monitor: ReturnType<typeof setInterval>
  onMounted(() => {
    monitor = setInterval(checkSession, 30000)
    document.addEventListener('visibilitychange', checkSession)
    window.addEventListener('session-ended', leaveSession)
    void enterSession().finally(() => {
      restoring.value = false
    })
  })
  onBeforeUnmount(() => {
    clearInterval(monitor)
    document.removeEventListener('visibilitychange', checkSession)
    window.removeEventListener('session-ended', leaveSession)
  })
</script>

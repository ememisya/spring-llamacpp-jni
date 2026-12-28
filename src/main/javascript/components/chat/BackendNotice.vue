<template>
  <div v-if="connectionError" class="pa-4">
    <v-alert
      variant="tonal"
      type="warning"
      :title="t('backendConnectionTitle')"
    >
      <div class="d-flex align-center flex-wrap ga-3">
        {{ connectionError }}
        <v-btn
          size="small"
          variant="text"
          :loading="requestPending"
          @click="emit('retry')"
        >
          {{ t('retryConnection') }}
        </v-btn>
      </div>
    </v-alert>
  </div>

  <div v-else-if="missingModel" class="pa-4">
    <v-alert variant="tonal" type="info">
      <div class="d-flex align-center flex-wrap ga-3">
        {{ t('noChatModel') }}
        <v-btn
          size="small"
          variant="text"
          data-drawer-toggle
          @click="emit('configure')"
        >
          {{ t('configureModels') }}
        </v-btn>
      </div>
    </v-alert>
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  defineProps<{
    connectionError: string
    requestPending: boolean
    missingModel: boolean
  }>()
  const emit = defineEmits<{ retry: []; configure: [] }>()
  const { t } = useI18n()
</script>

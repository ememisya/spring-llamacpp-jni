<template>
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
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { useAudio } from '@/composables/useAudio'
  import AudioVolumeSlider from './AudioVolumeSlider.vue'

  const { t } = useI18n()
  const { audioVolume } = useAudio()
</script>

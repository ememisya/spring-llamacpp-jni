<template>
  <v-slider
    v-model="volumePercent"
    min="0"
    max="100"
    step="1"
    density="compact"
    hide-details
    :aria-label="t('audioVolumeTitle')"
  >
    <template #label>
      <span class="text-caption">
        {{ t('audioVolumePercentLabel', { percent: volumePercent }) }}
      </span>
    </template>
  </v-slider>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useAudio } from '@/composables/useAudio'

  const { t } = useI18n()
  const { audioVolume } = useAudio()
  const volumePercent = computed({
    get: () => Math.round(audioVolume.value * 100),
    set: (percent: number) => {
      audioVolume.value = percent / 100
    },
  })
</script>

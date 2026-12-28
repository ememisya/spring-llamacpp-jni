<template>
  <v-btn
    v-if="audioClips.length > 0"
    :icon="isPlaying ? 'mdi-pause' : 'mdi-play'"
    size="x-small"
    density="compact"
    variant="text"
    :aria-label="
      userMessage
        ? t(isPlaying ? 'pauseAudioTitle' : 'playAudioTitle')
        : t(isPlaying ? 'pauseAssistantAudioLabel' : 'playAssistantAudioLabel')
    "
    :title="isPlaying ? t('pauseAudioTitle') : t('playAudioTitle')"
    @click.stop="toggleMessageAudio(messageId, audioClips)"
  />
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useAudio } from '@/composables'

  const { t } = useI18n()

  const props = defineProps<{
    messageId: string | number
    audioClips: string[]
    userMessage?: boolean
  }>()

  const { playingAudioId, toggleMessageAudio, stopMessageAudio } = useAudio()
  const isPlaying = computed(() => playingAudioId.value === props.messageId)

  onBeforeUnmount(() => stopMessageAudio(props.messageId))
</script>

<template>
  <v-btn
    v-if="audioClips.length > 0"
    class="audio-toggle"
    :icon="isPlaying ? 'mdi-pause' : 'mdi-play'"
    size="x-small"
    density="compact"
    variant="text"
    :aria-label="
      isPlaying ? t('pauseAssistantAudioLabel') : t('playAssistantAudioLabel')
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
  }>()

  const {
    playingAudioId,
    playMessageAudio,
    toggleMessageAudio,
    stopMessageAudio,
  } = useAudio()
  const isPlaying = computed(() => playingAudioId.value === props.messageId)

  function playTrack(audioClips = props.audioClips): Promise<boolean> {
    return playMessageAudio(props.messageId, audioClips)
  }

  onBeforeUnmount(() => stopMessageAudio(props.messageId))

  defineExpose({ playTrack })
</script>

<style scoped lang="scss">
  .audio-toggle {
    position: absolute;
    top: 5px;
    right: 5px;
    z-index: 1;
    width: 10px;
    height: 10px;
    min-width: 10px;
    min-height: 10px;
    padding: 0;
  }
</style>

<template>
  <template v-if="visible">
    <span
      ref="preview"
      class="preview-text"
      :class="{
        'animate-pulse': progress?.text === undefined && !generatingSpeech,
        'font-italic':
          progress?.text === undefined || progress?.stage === 'encodingSpeech',
      }"
    >
      <template v-if="segments.length">
        <component
          :is="segment.bold ? 'strong' : 'span'"
          v-for="(segment, index) in segments"
          :key="index"
          >{{ segment.text }}</component
        >
      </template>
      <template v-else>{{ t('waitingForGeneratedText') }}</template>
    </span>
    <span v-if="progress" class="d-block mt-2 text-caption" role="status">{{
      t(progress.stage)
    }}</span>
  </template>
</template>

<script setup lang="ts">
  import { computed, nextTick, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getTurnPreview } from '@/api/chat'
  import { isBackendUnavailable } from '@/utils/request'
  import type { ChatTurnProgress } from '@/utils/chat-turn'

  const props = defineProps<{
    turnId: string | null
    progress: ChatTurnProgress | null
    visible: boolean
    previewReady: boolean
  }>()
  const { t } = useI18n()
  const text = ref('')
  const preview = ref<HTMLElement | null>(null)
  const visibleText = computed(() => props.progress?.text ?? text.value)
  const generatingSpeech = computed(
    () => props.progress?.stage === 'generatingSpeech',
  )
  const completedStreamClips = ref(new Set<number>())
  const segments = computed(() => {
    const text = visibleText.value
    if (!text) return []
    const clips = props.progress?.speechClips
    if (!clips || props.progress?.stage === 'encodingSpeech') {
      return [{ text, bold: props.progress?.stage === 'analyzingEmotion' }]
    }

    const segments: { text: string; bold: boolean }[] = []
    let start = 0
    let sentencePrefixComplete = true
    for (const [
      index,
      { sourceEnd, complete, continuesSentence },
    ] of clips.entries()) {
      // Splitting a long sentence can spread a single spoken word across clips.
      sentencePrefixComplete =
        (complete || completedStreamClips.value.has(index)) &&
        (!continuesSentence || sentencePrefixComplete)
      const content = text.slice(start, sourceEnd)
      start = sourceEnd
      if (!content) continue
      const last = segments.at(-1)
      if (last?.bold === sentencePrefixComplete) last.text += content
      else segments.push({ text: content, bold: sentencePrefixComplete })
    }
    return segments
  })
  let complete = false

  watch(
    () => props.turnId,
    () => {
      completedStreamClips.value = new Set()
      text.value = ''
      complete = false
    },
  )
  watch(visibleText, () => {
    const element = preview.value
    if (
      element &&
      element.scrollHeight - element.scrollTop - element.clientHeight <= 4
    ) {
      void nextTick(() => {
        element.scrollTop = element.scrollHeight
      })
    }
  })

  watch(
    [
      () => props.turnId,
      () => props.visible,
      () => props.previewReady,
      () => props.progress?.text,
      () => generatingSpeech.value && props.progress?.trackStreamClips,
    ],
    ([turnId, visible, ready, finalText, trackSpeech], _, onCleanup) => {
      if (
        !turnId ||
        !visible ||
        !ready ||
        (!trackSpeech && (finalText !== undefined || complete))
      )
        return
      const controller = new AbortController()
      let timer: ReturnType<typeof setTimeout> | undefined
      onCleanup(() => {
        controller.abort()
        clearTimeout(timer)
      })

      async function refresh(id: string) {
        try {
          const result = await getTurnPreview(id, { signal: controller.signal })
          if (controller.signal.aborted) return
          if (trackSpeech)
            completedStreamClips.value = new Set(result.completedSpeechClips)
          text.value = result.text
          complete = result.complete
        } catch (error) {
          if (!isBackendUnavailable(error)) return
        }
        if ((trackSpeech || !complete) && !controller.signal.aborted) {
          timer = setTimeout(() => void refresh(id), 2000)
        }
      }

      void refresh(turnId)
    },
    { immediate: true },
  )
</script>

<style scoped>
  .preview-text {
    display: block;
    overflow-y: auto;
    overflow-wrap: anywhere;
    white-space: pre-wrap;
  }
</style>

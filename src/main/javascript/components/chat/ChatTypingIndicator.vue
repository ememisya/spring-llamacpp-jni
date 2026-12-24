<template>
  <ChatBubble role="assistant" flush>
    <template v-if="turnId" #actions>
      <v-btn
        class="bubble-action"
        icon="mdi-close-circle-outline"
        size="x-small"
        density="compact"
        variant="text"
        :aria-label="t('cancelGeneration')"
        :title="t('cancelGeneration')"
        @click.stop="emit('cancel')"
      />
    </template>
    <div
      v-if="
        progress?.stage === 'generatingImage' ||
        progress?.stage === 'writingScenePrompt'
      "
      class="pa-4 pr-8"
    >
      <div class="preview-text">{{ progress.text }}</div>
      <div class="mt-2 text-caption" role="status">
        {{
          image
            ? t(`imageProgress.${image.stage}`, {
                step: image.step,
                total: image.totalSteps,
              })
            : t(progress.stage)
        }}
        <div v-if="progress.stalled" class="text-warning">
          {{ t('imageStalled') }}
        </div>
      </div>
      <v-progress-linear
        class="mt-1"
        rounded
        :aria-label="t(progress.stage)"
        :indeterminate="image?.stage !== 'DENOISING'"
        :max="image?.totalSteps || 1"
        :model-value="image?.step ?? 0"
        color="primary"
      />
    </div>
    <button
      v-else
      class="typing-toggle"
      :class="{ 'pr-7': turnId }"
      type="button"
      :aria-expanded="expanded"
      :title="t(expanded ? 'hideGeneratedText' : 'showGeneratedText')"
      @click="togglePreview"
    >
      <template v-if="expanded">
        <span
          ref="preview"
          class="preview-text"
          :class="{
            'animate-pulse': progress?.text === undefined && !generatingSpeech,
            'font-italic':
              progress?.text === undefined ||
              progress?.stage === 'encodingSpeech',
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
      <span
        v-else
        class="font-italic"
        :class="{ 'animate-pulse': !generatingSpeech }"
        role="status"
        >{{ t('aiIsTypingMessage')
        }}<span :class="{ 'typing-dots': !generatingSpeech }" aria-hidden="true"
          ><span>.</span><span>.</span><span>.</span></span
        ></span
      >
    </button>
  </ChatBubble>
</template>

<script setup lang="ts">
  import { computed, nextTick, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getTurnPreview } from '@/api/chat'
  import { isBackendUnavailable } from '@/utils/request'
  import {
    readExpandedChatTurn,
    saveExpandedChatTurn,
    type ChatTurnProgress,
  } from '@/utils/chat-turn'
  import ChatBubble from './ChatBubble.vue'

  const props = withDefaults(
    defineProps<{
      turnId: string | null
      progress: ChatTurnProgress | null
      previewReady?: boolean
    }>(),
    { previewReady: true },
  )
  const { t } = useI18n()
  const emit = defineEmits<{ cancel: [] }>()
  const expanded = ref(false)
  const text = ref('')
  const preview = ref<HTMLElement | null>(null)
  const image = computed(() => props.progress?.image)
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

  function togglePreview() {
    expanded.value = !expanded.value
    if (props.turnId) saveExpandedChatTurn(expanded.value ? props.turnId : null)
  }

  watch(
    () => props.turnId,
    (turnId) => {
      expanded.value = turnId !== null && readExpandedChatTurn() === turnId
      completedStreamClips.value = new Set()
      text.value = ''
      complete = false
    },
    { immediate: true },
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
      expanded,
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
  .typing-toggle {
    display: block;
    width: 100%;
    padding: 16px 20px;
    text-align: start;
    cursor: pointer;
  }

  .preview-text {
    display: block;
    overflow-y: auto;
    overflow-wrap: anywhere;
    white-space: pre-wrap;
  }

  .typing-dots span {
    animation: blink 1.4s infinite both;
  }

  .typing-dots span:nth-child(2) {
    animation-delay: 0.2s;
  }

  .typing-dots span:nth-child(3) {
    animation-delay: 0.4s;
  }

  @keyframes blink {
    0%,
    100% {
      opacity: 0.2;
    }

    20% {
      opacity: 1;
    }
  }
</style>

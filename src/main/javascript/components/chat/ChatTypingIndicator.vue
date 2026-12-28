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
      class="pa-4"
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
      type="button"
      :aria-expanded="expanded"
      :title="t(expanded ? 'hideGeneratedText' : 'showGeneratedText')"
      @click="togglePreview"
    >
      <ChatTurnPreview
        :visible="expanded"
        :turn-id="turnId"
        :progress="progress"
        :preview-ready="previewReady ?? true"
      />
      <span
        v-if="!expanded"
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
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import ChatTurnPreview from './ChatTurnPreview.vue'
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
  const image = computed(() => props.progress?.image)
  const generatingSpeech = computed(
    () => props.progress?.stage === 'generatingSpeech',
  )

  function togglePreview() {
    expanded.value = !expanded.value
    if (props.turnId) saveExpandedChatTurn(expanded.value ? props.turnId : null)
  }

  watch(
    () => props.turnId,
    (turnId) => {
      expanded.value = turnId !== null && readExpandedChatTurn() === turnId
    },
    { immediate: true },
  )
</script>

<style scoped>
  .typing-toggle {
    display: block;
    width: 100%;
    padding: 12px;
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

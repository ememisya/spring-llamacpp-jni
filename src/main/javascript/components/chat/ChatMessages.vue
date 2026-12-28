<template>
  <v-list id="chat-messages" class="chat-messages">
    <div>
      <ChatMessageItem
        v-for="(message, index) in messages"
        :key="messageKey(message, index)"
        :row-key="messageKey(message, index)"
        :message="message"
        :can-recreate="!!canRecreate"
        :audio-disabled="!!audioDisabled || typing"
        :generating-audio="
          message.id != null && message.id === generatingAudioId
        "
        :audio-preview="
          message.id != null && message.id === generatingAudioId
            ? (audioPreview ?? null)
            : null
        "
        :image-model-id="imageModelId(message.imageDetails, props.models)"
        :summary="message.id == null ? undefined : groups.get(message.id)"
        :summaries="props.summaries"
        :summary-actions-disabled="!!summaryActionsDisabled"
        :editing="message.id != null && editing.includes(message.id)"
        @recreate="emit('recreate-image', message)"
        @generate-audio="emit('generate-audio', message)"
        @parameters="emit('model-parameters', $event)"
        @image-loaded="revealImage(index, $event)"
        @edit="emit('edit-message', $event)"
        @delete="emit('delete-message', $event)"
        @save="emit('update-message-content', $event)"
        @done="emit('finish-editing-message', $event)"
        @update-summary="emit('update-summary', $event)"
        @select-summary="emit('set-message-summary', message, $event)"
      />
    </div>
    <ChatTypingIndicator
      v-if="typing"
      :turn-id="typingTurnId ?? null"
      :progress="typingProgress ?? null"
      :preview-ready="typingPreviewReady ?? true"
      @cancel="emit('cancel-generation')"
    />
  </v-list>
</template>

<script setup lang="ts">
  import { computed, nextTick } from 'vue'
  import type { ModelEntry } from '@/domain'
  import { imageModelId } from '@/types/image'
  import type { ChatMessage, ChatMessageId } from '@/types'
  import { useAudio } from '@/composables'
  import ChatMessageItem from './ChatMessageItem.vue'
  import ChatTypingIndicator from './ChatTypingIndicator.vue'
  import type { ChatTurnProgress } from '@/utils/chat-turn'
  import { summariesByMessage, type ChatSummary } from '@/utils/chat-summary'

  const props = withDefaults(
    defineProps<{
      typing: boolean
      typingTurnId?: string | null
      typingProgress?: ChatTurnProgress | null
      typingPreviewReady?: boolean
      messages: ChatMessage[]
      models?: ModelEntry[]
      canRecreate?: boolean
      audioPreview?: { turnId: string; progress: ChatTurnProgress } | null
      generatingAudioId?: ChatMessageId | null
      audioDisabled?: boolean
      editing: ChatMessageId[]
      summaries?: ChatSummary[]
      summaryActionsDisabled?: boolean
    }>(),
    {
      typingTurnId: null,
      generatingAudioId: null,
      audioPreview: null,
      typingProgress: null,
      typingPreviewReady: true,
      models: () => [],
      summaries: () => [],
      summaryActionsDisabled: false,
    },
  )

  const emit = defineEmits<{
    'cancel-generation': []
    'recreate-image': [message: ChatMessage]
    'generate-audio': [message: ChatMessage]
    'model-parameters': [id: number]
    'edit-message': [id: ChatMessageId]
    'delete-message': [id: ChatMessageId]
    'finish-editing-message': [id: ChatMessageId]
    'update-message-content': [update: { id: ChatMessageId; content: string }]
    'update-summary': [update: { id: string; content: string }]
    'set-message-summary': [message: ChatMessage, summaryId: string | null]
  }>()

  const audio = useAudio()
  const groups = computed(() => summariesByMessage(props.summaries))

  function revealImage(index: number, event: Event) {
    if (
      index === props.messages.length - 1 &&
      event.target instanceof HTMLImageElement
    )
      event.target.scrollIntoView({ block: 'nearest' })
  }

  function messageKey(message: ChatMessage, index: number): string {
    const { id } = message
    return id == null ? `index:${index}` : `${typeof id}:${id}`
  }

  async function playMessageAudio(
    messageId: ChatMessageId,
    audioData: string[],
  ): Promise<boolean> {
    await nextTick()
    if (
      !props.messages.some(
        (message) => message.id === messageId && message.audio,
      )
    ) {
      return false
    }
    return audio.playMessageAudio(messageId, audioData)
  }

  defineExpose({ playMessageAudio })
</script>

<style scoped>
  .chat-messages {
    width: 100%;
    overflow: hidden auto;
    padding: 16px;
    display: flex;
    height: 50%;
    flex-direction: column;
    scroll-margin-bottom: 80px;
  }

  @media (width <= 600px) {
    .chat-messages {
      padding-inline: 8px;
    }
  }

  .chat-messages[class~='v-theme--dark'] {
    background-color: transparent;
  }
</style>

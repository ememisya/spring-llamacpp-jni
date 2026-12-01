<template>
  <v-list id="chat-messages" class="chat-messages">
    <div>
      <ChatMessageItem
        v-for="(message, index) in messages"
        :key="messageKey(message, index)"
        :row-key="messageKey(message, index)"
        :message="message"
        :editing="message.id != null && editing.includes(message.id)"
        @edit="emit('edit-message', $event)"
        @delete="emit('delete-message', $event)"
        @save="emit('update-message-content', $event)"
      />
    </div>
    <ChatTypingIndicator v-if="typing" />
  </v-list>
</template>

<script setup lang="ts">
  import { nextTick } from 'vue'
  import type { ChatMessage, ChatMessageId } from '@/types'
  import { useAudio } from '@/composables'
  import ChatMessageItem from './ChatMessageItem.vue'
  import ChatTypingIndicator from './ChatTypingIndicator.vue'

  const props = defineProps<{
    typing: boolean
    messages: ChatMessage[]
    editing: ChatMessageId[]
  }>()

  const emit = defineEmits<{
    'edit-message': [id: ChatMessageId]
    'delete-message': [id: ChatMessageId]
    'update-message-content': [update: { id: ChatMessageId; content: string }]
  }>()

  const audio = useAudio()

  function messageKey(message: ChatMessage, index: number): string {
    const { id } = message
    return id == null ? `index:${index}` : `${typeof id}:${id}`
  }

  async function playMessageAudio(
    messageId: ChatMessageId,
    audioData: string | string[],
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
</style>

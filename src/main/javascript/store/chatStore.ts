import { defineStore } from 'pinia'
import type { ChatMessage, ChatMessageId } from '@/types'
import type { ChatStateView } from '@/model'

interface ChatStateData {
  messages: ChatMessage[]
  requestPending: boolean
}

export const useChatStore = defineStore('chat', {
  state: (): ChatStateData => ({
    messages: [],
    requestPending: false,
  }),

  getters: {
    chatCount: (state) => state.messages.length,
  },

  actions: {
    addMessage(message: ChatMessage): void {
      this.messages.push(message)
    },

    updateMessage(id: ChatMessageId, content: string): void {
      const message = this.messages.find((message) => message.id === id)
      if (message && message.content !== content) {
        message.content = content
        delete message.sentenceEmotions
      }
    },

    deleteMessage(id: ChatMessageId): void {
      const index = this.messages.findIndex((message) => message.id === id)
      if (index !== -1) this.messages.splice(index, 1)
    },

    restoreMessageAudio(
      tracks: ReadonlyMap<ChatMessageId, NonNullable<ChatMessage['audio']>>,
    ): void {
      for (const message of this.messages) {
        if (message.id == null) continue
        const audio = tracks.get(message.id)
        if (audio) message.audio = audio
      }
    },

    restoreTranscript(messages: ChatStateView['messages']): void {
      this.messages = messages.filter((message) => message.role !== 'system')
    },

    clearChat(): void {
      this.messages = []
    },
  },
})

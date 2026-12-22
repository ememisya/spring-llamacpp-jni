import { defineStore } from 'pinia'
import {
  canSummarize,
  isImageMessage,
  type ChatMessage,
  type ChatMessageId,
} from '@/types/chat-message'
import type { ChatStateView } from '@/model'
import type { ChatTranscript } from '@/types/chat-state'
import type { ChatSummary } from '@/utils/chat-summary'
import { createUuid } from '@/utils/uuid'

export interface SummaryPause {
  modelId: number
  triggerPercent: number
}

interface ChatStateData extends ChatTranscript {
  summaryPause: SummaryPause | null
  requestPending: boolean
}

export const useChatStore = defineStore('chat', {
  state: (): ChatStateData => ({
    messages: [],
    summaries: [],
    summaryPause: null,
    requestPending: false,
  }),

  getters: {
    chatCount: (state) =>
      state.messages.filter((message) => !isImageMessage(message)).length,
  },

  actions: {
    addMessage(message: ChatMessage): void {
      this.messages.push(message)
    },

    updateMessage(id: ChatMessageId, content: string): void {
      const message = this.messages.find((message) => message.id === id)
      if (message && !isImageMessage(message) && message.content !== content) {
        message.content = content
        delete message.sentenceEmotions
      }
    },

    deleteMessage(id: ChatMessageId): void {
      const index = this.messages.findIndex((message) => message.id === id)
      if (index === -1) return
      this.$patch((state) => {
        state.messages.splice(index, 1)
        state.summaries = state.summaries.flatMap((summary) => {
          if (!summary.messageIds.includes(id)) return [summary]
          const messageIds = summary.messageIds.filter((item) => item !== id)
          return messageIds.length ? [{ ...summary, messageIds }] : []
        })
      })
    },

    addSummary(
      summary: ChatSummary,
      replacedIds: readonly string[] = [],
    ): void {
      if (this.summaries.some(({ id }) => id === summary.id)) return
      const covered = new Set(summary.messageIds)
      const messageIds = this.messages.flatMap((message) =>
        canSummarize(message) && message.id != null && covered.has(message.id)
          ? [message.id]
          : [],
      )
      if (
        !summary.content.trim() ||
        (summary.messageIds.length && !messageIds.length)
      )
        return
      const replaced = new Set(replacedIds)
      this.summaries = [
        ...this.summaries.map((entry) =>
          replaced.has(entry.id) ? { ...entry, messageIds: [] } : entry,
        ),
        { ...summary, messageIds },
      ]
    },

    updateSummary(id: string, content: string): void {
      const summary = this.summaries.find((summary) => summary.id === id)
      if (summary && content.trim()) summary.content = content
    },

    createSummary(content: string): string | null {
      if (!content.trim()) return null
      const id = createUuid()
      this.addSummary({ id, content, messageIds: [] })
      return id
    },

    deleteSummary(id: string): void {
      this.summaries = this.summaries.filter((summary) => summary.id !== id)
    },

    setMessageSummary(message: ChatMessage, summaryId: string | null): void {
      if (
        !this.messages.includes(message) ||
        !canSummarize(message) ||
        (summaryId !== null &&
          !this.summaries.some(({ id }) => id === summaryId))
      )
        return
      const messageId = message.id ?? createUuid()
      this.$patch((state) => {
        message.id = messageId
        state.summaries = state.summaries.map((summary) => {
          const assigned = summary.messageIds.includes(messageId)
          if (summary.id === summaryId && !assigned) {
            return {
              ...summary,
              messageIds: [...summary.messageIds, messageId],
            }
          }
          if (summary.id !== summaryId && assigned) {
            return {
              ...summary,
              messageIds: summary.messageIds.filter((id) => id !== messageId),
            }
          }
          return summary
        })
      })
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

    restoreTranscript(
      messages: ChatStateView['messages'],
      summaries: ChatStateView['summaries'] = [],
    ): void {
      this.$patch((state) => {
        state.messages = messages.filter((message) => message.role !== 'system')
        state.summaryPause = null
        state.summaries = summaries.flatMap(
          ({ content, messageIndexes, details }, index) => {
            const messageIds = messageIndexes.flatMap((position) => {
              const message = messages[position]
              return message?.id != null && canSummarize(message)
                ? [message.id]
                : []
            })
            return messageIds.length || messageIndexes.length === 0
              ? [
                  {
                    id: `saved-summary:${index}`,
                    content,
                    messageIds,
                    ...(details && { details }),
                  },
                ]
              : []
          },
        )
      })
    },

    replaceTranscript({ messages, summaries }: ChatTranscript): void {
      this.$patch({ messages, summaries, summaryPause: null })
    },
  },
})

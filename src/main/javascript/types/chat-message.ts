import type { ChatMessage as WireChatMessage } from '@/domain/chat-message'

export type ChatMessageId = string | number

export interface ChatMessage extends Omit<WireChatMessage, 'id'> {
  id?: ChatMessageId
  audio?: string[]
}

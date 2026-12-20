import type { ChatMessage as WireChatMessage } from '@/domain/chat-message'

export type ChatMessageId = string | number

export interface ChatMessage extends Omit<WireChatMessage, 'id'> {
  id?: ChatMessageId
  audio?: string[]
}

// The details survive reloads while IndexedDB is still reading the pixels.
export function isImageMessage(message: ChatMessage): boolean {
  return message.imageDetails != null || message.imagePng != null
}

export function canSummarize(message: ChatMessage): boolean {
  return message.role !== 'system' && !isImageMessage(message)
}

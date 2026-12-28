import type { ChatMessage as WireChatMessage } from '@/domain/chat-message'

export type ChatMessageId = string | number

export interface ChatMessage extends Omit<WireChatMessage, 'id'> {
  id?: ChatMessageId
}

/** Keep the editable transcript and image metadata separate from large binary attachments. */
export function withoutMessageMedia(message: ChatMessage): ChatMessage {
  const copy = { ...message }
  delete copy.audio
  delete copy.imagePng
  delete copy.imageReferences
  return copy
}

// The details survive reloads while IndexedDB is still reading the pixels.
export function isImageMessage(message: ChatMessage): boolean {
  return message.imageDetails != null || message.imagePng != null
}

export function canSummarize(message: ChatMessage): boolean {
  return message.role !== 'system' && !isImageMessage(message)
}

// Generated from Java during Maven process-classes.

import type { ChatMessageRole } from './chat-message-role'
import type { ChatSentenceEmotion } from './chat-sentence-emotion'

export interface ChatMessage {
  id?: number
  role: ChatMessageRole
  content: string
  emotion?: Record<string, number>
  sentenceEmotions?: ChatSentenceEmotion[]
}

// Generated from Java during Maven process-classes.

import type { ChatMessageRole } from './chat-message-role'
import type { ChatSentenceEmotion } from './chat-sentence-emotion'
import type { ImageDetails } from './image-details'

export interface ChatMessage {
  id?: number
  role: ChatMessageRole
  content: string
  imagePng?: string
  imageReferences?: string[]
  audio?: string[]
  emotion?: Record<string, number>
  sentenceEmotions?: ChatSentenceEmotion[]
  imageDetails?: ImageDetails
}

import type { ChatSummary } from '@/utils/chat-summary'
import type { ChatMessage } from './chat-message'

export interface ChatTranscript {
  messages: ChatMessage[]
  summaries: ChatSummary[]
}

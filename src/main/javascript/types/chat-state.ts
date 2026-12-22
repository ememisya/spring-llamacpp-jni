import type { ChatStateIdentifier } from '@/model/chat-state-identifier'
import type { ChatSummary } from '@/utils/chat-summary'
import type { ChatMessage } from './chat-message'

export interface ChatTranscript {
  messages: ChatMessage[]
  summaries: ChatSummary[]
}

export type ChatStateIdentifierMap = Map<number, ChatStateIdentifier[]>

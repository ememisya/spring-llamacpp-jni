// Generated from Java during Maven process-classes.

import type { ChatMessage } from '@/domain/chat-message'
import type { ChatParams } from '@/domain/chat-params'

export interface SummaryRequest {
  modelEntryId: number
  chatModelId: number
  chatParams: ChatParams
  messages: ChatMessage[]
}

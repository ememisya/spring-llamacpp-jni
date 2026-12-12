// Generated from Java during Maven process-classes.

import type { ChatMessage } from '@/domain/chat-message'
import type { ChatParams } from '@/domain/chat-params'
import type { ChatSummaryGroup } from './chat-summary-group'

export interface SaveChatStateRequest {
  modelEntryId: number | null
  chatParams: ChatParams
  messages: ChatMessage[]
  summaries?: ChatSummaryGroup[]
}

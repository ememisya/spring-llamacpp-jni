// Generated from Java during Maven process-classes.

import type { ChatMessage } from '@/domain/chat-message'
import type { ChatParams } from '@/domain/chat-params'
import type { ChatStateConfiguration } from './chat-state-configuration'
import type { ChatSummaryGroup } from './chat-summary-group'
import type { ModelRegistration } from './model-registration'

export interface ChatStateView {
  id: number
  timestamp: string
  modelEntryId: number | null
  chatParams: ChatParams
  modelChatParams: Record<string, ChatParams>
  modelEntries: ModelRegistration[]
  configuration: ChatStateConfiguration
  messages: ChatMessage[]
  summaries?: ChatSummaryGroup[]
}

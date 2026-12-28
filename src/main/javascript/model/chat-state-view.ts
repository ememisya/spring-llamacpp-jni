// Generated from Java during Maven process-classes.

import type { ChatMessage } from '@/domain/chat-message'
import type { ChatParams } from '@/domain/chat-params'
import type { ChatStateConfiguration } from './chat-state-configuration'
import type { ChatSummaryGroup } from './chat-summary-group'
import type { DraftReference } from '@/domain/draft-reference'
import type { ModelRegistration } from './model-registration'
import type { StatePreferences } from '@/domain/state-preferences'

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
  name?: string | null
  preferences?: StatePreferences | null
  draftReferences?: DraftReference[]
}

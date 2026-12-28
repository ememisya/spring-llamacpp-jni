// Generated from Java during Maven process-classes.

import type { ChatMessage } from '@/domain/chat-message'
import type { ChatParams } from '@/domain/chat-params'
import type { ChatSummaryGroup } from './chat-summary-group'
import type { DraftReference } from '@/domain/draft-reference'
import type { StatePreferences } from '@/domain/state-preferences'

export interface SaveChatStateRequest {
  modelEntryId: number | null
  chatParams: ChatParams
  messages: ChatMessage[]
  summaries?: ChatSummaryGroup[]
  name?: string | null
  preferences?: StatePreferences | null
  draftReferences?: DraftReference[]
}

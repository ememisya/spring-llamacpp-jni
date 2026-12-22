// Generated from Java during Maven process-classes.

import type { ChatMessage } from './chat-message'
import type { SummaryDetails } from './summary-details'

export interface ChatSummary {
  content: string
  details: SummaryDetails | null
  messages: ChatMessage[]
}

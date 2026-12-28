// Generated from Java during Maven process-classes.

import type { ChatMessage } from './chat-message'
import type { StatePreferences } from './state-preferences'

export interface ChatState {
  id: number
  timestamp: string
  name: string | null
  preferences: StatePreferences | null
  messages: ChatMessage[]
}

// Generated from Java during Maven process-classes.

import type { ChatFlowComparison } from './chat-flow-comparison'
import type { ChatFlowJoin } from './chat-flow-join'

export interface ChatFlowEmotionConditionSettings {
  category: string | null
  operator: ChatFlowComparison
  threshold: number | null
  join: ChatFlowJoin
}

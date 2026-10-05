// Generated from Java during Maven process-classes.

import type { ChatFlowEmotionConditionSettings } from './chat-flow-emotion-condition-settings'

export interface ChatFlowRuleSettings {
  id: number | null
  previousModels: number[]
  emotions: ChatFlowEmotionConditionSettings[]
  targetModelId: number | null
}

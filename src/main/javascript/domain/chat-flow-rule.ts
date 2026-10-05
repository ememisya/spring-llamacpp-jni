// Generated from Java during Maven process-classes.

import type { ChatFlowEmotionCondition } from './chat-flow-emotion-condition'
import type { ChatFlowModelCondition } from './chat-flow-model-condition'
import type { ModelEntry } from './model-entry'

export interface ChatFlowRule {
  id: number
  targetModelId: number
  targetModel: ModelEntry
  previousModels: ChatFlowModelCondition[]
  emotions: ChatFlowEmotionCondition[]
}

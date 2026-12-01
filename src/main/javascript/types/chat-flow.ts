import type { GoEmotionCategory } from './chat'

export type ChatFlowJoin = 'AND' | 'OR'
export type ChatFlowComparison = 'GT' | 'EQ' | 'LT' | 'GTE' | 'LTE'

export interface ChatFlowModelCondition {
  modelId: number
  join: ChatFlowJoin
}

export interface ChatFlowEmotionCondition {
  category: GoEmotionCategory | null
  operator: ChatFlowComparison
  threshold: number | null
  join: ChatFlowJoin
}

export interface ChatFlowRule {
  id: number | null
  previousModels: ChatFlowModelCondition[]
  emotions: ChatFlowEmotionCondition[]
  targetModelId: number | null
}

/** The shared chat flow is represented by its rules in priority order. */
export type ChatFlow = ChatFlowRule[]

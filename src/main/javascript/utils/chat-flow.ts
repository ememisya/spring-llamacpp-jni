import type {
  ChatFlowComparison,
  ChatFlowJoin,
  ChatFlowRule,
  GoEmotionClassifier,
} from '@/types'

const compare: Record<
  ChatFlowComparison,
  (score: number, threshold: number) => boolean
> = {
  GT: (score, threshold) => score > threshold,
  EQ: (score, threshold) => score === threshold,
  LT: (score, threshold) => score < threshold,
  GTE: (score, threshold) => score >= threshold,
  LTE: (score, threshold) => score <= threshold,
}

export function isCompleteChatFlowRule(rule: ChatFlowRule): boolean {
  return (
    rule.targetModelId !== null &&
    rule.emotions.length > 0 &&
    rule.emotions.every(
      ({ category, threshold }) =>
        category !== null &&
        typeof threshold === 'number' &&
        Number.isFinite(threshold) &&
        threshold >= 0 &&
        threshold <= 100,
    )
  )
}

/** Evaluates OR-separated groups of AND conditions in the user's order. */
function matches<T extends { join: ChatFlowJoin }>(
  conditions: T[],
  predicate: (condition: T) => boolean,
): boolean {
  let groupMatches = true
  for (const [index, condition] of conditions.entries()) {
    if (index > 0 && condition.join === 'OR') {
      if (groupMatches) return true
      groupMatches = true
    }
    groupMatches = groupMatches && predicate(condition)
  }
  return groupMatches
}

/** Picks the first matching rule with a destination that is still registered for chat. */
export function findChatFlowTarget(
  rules: ChatFlowRule[],
  previousModelId: number,
  scores: Partial<GoEmotionClassifier>,
  chatModelIds: ReadonlySet<number>,
): number | null {
  for (const rule of rules) {
    if (rule.targetModelId === null || !chatModelIds.has(rule.targetModelId))
      continue
    if (
      rule.previousModels.length > 0 &&
      !rule.previousModels.some(({ modelId }) => modelId === previousModelId)
    )
      continue
    if (
      rule.emotions.length &&
      matches(rule.emotions, ({ category, operator, threshold }) => {
        const score = category === null ? undefined : scores[category]
        return (
          typeof score === 'number' &&
          Number.isFinite(score) &&
          threshold !== null &&
          compare[operator](score, threshold)
        )
      })
    ) {
      return rule.targetModelId
    }
  }
  return null
}

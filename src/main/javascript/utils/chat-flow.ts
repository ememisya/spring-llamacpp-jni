import { GO_EMOTION_CATEGORIES } from '@/types'
import type { GoEmotionClassifier } from '@/types'
import type { ChatSentenceEmotion } from '@/domain'
import type {
  ChatFlowComparison,
  ChatFlowEmotionConditionSettings,
  ChatFlowRuleSettings,
  TtsDescriptionRuleSettings,
} from '@/model'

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

export function isCompleteChatFlowRule(rule: ChatFlowRuleSettings): boolean {
  return (
    rule.targetModelId !== null && hasCompleteEmotionConditions(rule.emotions)
  )
}

export function isCompleteTtsDescriptionRule(
  rule: TtsDescriptionRuleSettings,
): boolean {
  return (
    hasSpeechDescription(rule.description) &&
    hasCompleteEmotionConditions(rule.emotions)
  )
}

export function hasSpeechDescription(description: string): boolean {
  return description.trim().length > 0
}

export function isValidEmotionThreshold(threshold: number | null): boolean {
  return (
    threshold !== null &&
    Number.isFinite(threshold) &&
    threshold >= 0 &&
    threshold <= 100
  )
}

function hasCompleteEmotionConditions(
  conditions: ChatFlowEmotionConditionSettings[],
): boolean {
  return (
    conditions.length > 0 &&
    conditions.every(
      ({ category, threshold }) =>
        category !== null && isValidEmotionThreshold(threshold),
    )
  )
}

export function emptyEmotionCondition(): ChatFlowEmotionConditionSettings {
  return { category: null, operator: 'GT', threshold: null, join: 'AND' }
}

/** Evaluates OR-separated groups of AND conditions in the user's order. */
function matchesEmotionConditions(
  conditions: ChatFlowEmotionConditionSettings[],
  scores: Record<string, number | undefined>,
): boolean {
  if (conditions.length === 0) return false
  let groupMatches = true
  for (const [index, condition] of conditions.entries()) {
    if (index > 0 && condition.join === 'OR') {
      if (groupMatches) return true
      groupMatches = true
    }
    const { category, operator, threshold } = condition
    const score = category === null ? undefined : scores[category]
    groupMatches =
      groupMatches &&
      typeof score === 'number' &&
      Number.isFinite(score) &&
      threshold !== null &&
      compare[operator](score, threshold)
  }
  return groupMatches
}

/** Picks the first matching rule with a destination that is still registered for chat. */
export function findChatFlowTarget(
  rules: ChatFlowRuleSettings[],
  previousModelId: number,
  scores: Partial<GoEmotionClassifier>,
  chatModelIds: ReadonlySet<number>,
): number | null {
  for (const rule of rules) {
    if (rule.targetModelId === null || !chatModelIds.has(rule.targetModelId))
      continue
    if (
      rule.previousModels.length > 0 &&
      !rule.previousModels.includes(previousModelId)
    )
      continue
    if (matchesEmotionConditions(rule.emotions, scores)) {
      return rule.targetModelId
    }
  }
  return null
}

/** Returns the first matching Parler description, or falls back to its built-in voice. */
export function findTtsDescription(
  rules: TtsDescriptionRuleSettings[],
  scores: Partial<GoEmotionClassifier>,
): string | undefined {
  return rules.find((rule) => matchesEmotionConditions(rule.emotions, scores))
    ?.description
}

/** Sentence scores take precedence over any separate full-reply score in older saved messages. */
export function replyEmotionScores(
  sentences: readonly ChatSentenceEmotion[] | undefined,
  response: GoEmotionClassifier | undefined,
): GoEmotionClassifier | undefined {
  if (!sentences?.length) return response
  return averageSentenceEmotions(sentences.map(({ scores }) => scores))
}

/** Averages each reported category across equally weighted, successfully scored sentences. */
export function averageSentenceEmotions(
  sentences: readonly GoEmotionClassifier[],
): GoEmotionClassifier | undefined {
  if (!sentences.length) return undefined

  const average: GoEmotionClassifier = {}
  for (const category of GO_EMOTION_CATEGORIES) {
    let total = 0
    let reported = false
    for (const scores of sentences) {
      const score = scores[category]
      if (score === undefined) continue
      total += score
      reported = true
    }
    // A category omitted from a scored sentence contributes zero.
    if (reported) average[category] = total / sentences.length
  }
  return average
}

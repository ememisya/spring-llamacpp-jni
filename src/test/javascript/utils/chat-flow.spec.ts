import { describe, expect, it } from 'vitest'
import { findChatFlowTarget } from '@/utils/chat-flow'
import type { ChatFlowComparison, ChatFlowRule } from '@/types'

const chatModels = new Set([1, 2, 3])
const firstRule: ChatFlowRule = {
  id: 10,
  previousModels: [
    { modelId: 1, join: 'AND' },
    { modelId: 2, join: 'AND' },
  ],
  emotions: [
    { category: 'anger', operator: 'GT', threshold: 30, join: 'AND' },
    { category: 'curiosity', operator: 'GTE', threshold: 17, join: 'AND' },
    { category: 'joy', operator: 'LTE', threshold: 5, join: 'OR' },
  ],
  targetModelId: 3,
}

describe('Chat Flow rule evaluation', () => {
  it('matches any previous model, including legacy AND rows, and applies emotion precedence', () => {
    expect(
      findChatFlowTarget(
        [firstRule],
        1,
        { anger: 31, curiosity: 17, joy: 10 },
        chatModels,
      ),
    ).toBe(3)
    expect(
      findChatFlowTarget(
        [firstRule],
        2,
        { anger: 10, curiosity: 16, joy: 5 },
        chatModels,
      ),
    ).toBe(3)
    expect(
      findChatFlowTarget(
        [firstRule],
        3,
        { anger: 31, curiosity: 20, joy: 5 },
        chatModels,
      ),
    ).toBeNull()
    expect(
      findChatFlowTarget(
        [firstRule],
        1,
        { anger: 30, curiosity: 17, joy: 6 },
        chatModels,
      ),
    ).toBeNull()
  })

  it('picks the first matching rule with an available destination', () => {
    const secondRule: ChatFlowRule = { ...firstRule, id: 11, targetModelId: 2 }
    const scores = { joy: 4 }
    expect(
      findChatFlowTarget([firstRule, secondRule], 1, scores, chatModels),
    ).toBe(3)
    expect(
      findChatFlowTarget([secondRule, firstRule], 1, scores, chatModels),
    ).toBe(2)
    expect(
      findChatFlowTarget([firstRule, secondRule], 1, scores, new Set([1, 2])),
    ).toBe(2)
  })

  it.each<[ChatFlowComparison, number, boolean]>([
    ['GT', 17.5, false],
    ['EQ', 17.5, true],
    ['LT', 17.5, false],
    ['LTE', 17.5, true],
    ['GTE', 17.5, true],
    ['LT', 17.6, true],
  ])(
    'evaluates %s against %s on the percentage scale',
    (operator, threshold, matched) => {
      const rule: ChatFlowRule = {
        ...firstRule,
        previousModels: [],
        emotions: [{ category: 'curiosity', operator, threshold, join: 'AND' }],
      }
      expect(
        findChatFlowTarget([rule], 2, { curiosity: 17.5 }, chatModels),
      ).toBe(matched ? 3 : null)
      expect(findChatFlowTarget([rule], 2, {}, chatModels)).toBeNull()
    },
  )
})

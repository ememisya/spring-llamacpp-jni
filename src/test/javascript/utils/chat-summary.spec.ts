import { describe, expect, it } from 'vitest'
import { chatPrompt, summaryPrompt } from '@/utils/chat-summary'
import type { ChatMessage } from '@/types'

const earlier = [{ id: 'earlier', content: 'Earlier summary', messageIds: [1] }]
const originals: ChatMessage[] = [
  { id: 1, role: 'user', content: 'Already summarized' },
  { id: 2, role: 'assistant', content: 'Recent reply' },
]

describe('summary context', () => {
  it('places earlier summaries at the placeholder while preserving new message roles', () => {
    expect(
      summaryPrompt('Prior context is {pastSummaries}.', earlier, [
        originals[1]!,
      ]),
    ).toEqual([
      { role: 'system', content: 'Prior context is Earlier summary.' },
      { role: 'user', content: 'Earlier summary' },
      originals[1],
    ])
  })

  it('can summarize a group without supplying any earlier summaries', () => {
    expect(
      summaryPrompt(
        'Prior context: {pastSummaries}',
        [],
        [originals[1]!],
        '  \n ',
      ),
    ).toEqual([{ role: 'system', content: 'Prior context: ' }, originals[1]])
  })

  it('prepends earlier summaries after the system message and expands the final instruction', () => {
    expect(
      summaryPrompt(
        'Summarize the exchange.',
        earlier,
        [originals[1]!],
        'Use ${pastSummaries} as background.',
      ),
    ).toEqual([
      { role: 'system', content: 'Summarize the exchange.' },
      { role: 'user', content: 'Earlier summary' },
      originals[1],
      { role: 'user', content: 'Use Earlier summary as background.' },
    ])
    expect(
      summaryPrompt(
        '${pastSummaries}',
        [],
        [originals[1]!],
        '${pastSummaries}',
      ),
    ).toEqual([{ role: 'system', content: '' }, originals[1]])
  })

  it('includes system-role summaries in the single system message', () => {
    expect(chatPrompt('Base prompt', originals, earlier, 'system')).toEqual([
      { role: 'system', content: 'Base prompt\n\nEarlier summary' },
      { role: 'assistant', content: 'Recent reply' },
    ])
    expect(chatPrompt('Base prompt', originals, earlier)[1]).toEqual({
      role: 'user',
      content: 'Earlier summary',
    })
  })
})

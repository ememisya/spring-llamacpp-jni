import { expect, it } from 'vitest'
import type { ChatMessage } from '@/types'
import { formatTranscript } from '@/utils/transcript-download'

it('exports the original message records in JSON and labels text messages by speaker', () => {
  const messages: ChatMessage[] = [
    { id: 1, role: 'user', content: 'Question' },
    { id: 2, role: 'assistant', content: 'Answer\nWith a second line' },
  ]
  expect(JSON.parse(formatTranscript(messages, 'json'))).toEqual(messages)
  expect(formatTranscript(messages, 'txt')).toBe(
    'U:\nQuestion\n\nAI:\nAnswer\nWith a second line',
  )
})

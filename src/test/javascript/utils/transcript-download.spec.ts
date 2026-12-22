import { expect, it } from 'vitest'
import type { ChatMessage } from '@/types'
import { formatTranscript } from '@/utils/transcript-download'
import { readTranscript } from '@/utils/transcript-import'

it('exports the original message records in JSON and labels text messages by speaker', () => {
  const messages: ChatMessage[] = [
    { id: 1, role: 'user', content: 'Question' },
    { id: 2, role: 'assistant', content: 'Answer\nWith a second line' },
  ]
  const transcript = { messages, summaries: [] }
  expect(JSON.parse(formatTranscript(transcript, 'json'))).toEqual(transcript)
  expect(formatTranscript(transcript, 'txt')).toBe(
    'U:\nQuestion\n\nAI:\nAnswer\nWith a second line',
  )
})

it('includes linked and standalone summaries and keeps media in JSON only', async () => {
  const messages: ChatMessage[] = [
    { id: 1, role: 'user', content: 'Hello' },
    {
      id: 'reply',
      role: 'assistant',
      content: 'Welcome!',
      audio: ['data:audio/wav;base64,AQI='],
      sentenceEmotions: [{ start: 0, end: 8, scores: { joy: 40 } }],
    },
    {
      id: 'image',
      role: 'assistant',
      content: 'Generated image',
      imagePng: 'iVBORw0KGgo=',
      imageReferences: ['/9j/'],
      imageDetails: {
        prompt: 'A quiet lake\nat sunset',
        negativePrompt: 'Fog',
      },
    },
  ]
  const summaries = [
    {
      id: 'greeting',
      content: 'We greeted each other.',
      messageIds: [1, 'reply'],
      details: {
        modelId: 92,
        model: 'Notes',
        batchPercent: 25,
        contextPercent: 26.5,
      },
    },
    { id: 'draft', content: 'A separate note.', messageIds: [] },
  ]
  const transcript = { messages, summaries }
  expect(formatTranscript(transcript, 'txt')).toBe(
    'U:\nHello\n\nAI:\nWelcome!\n\nAI:\nA quiet lake\nat sunset' +
      '\n\nSummary 1:\nWe greeted each other.\n\nSummary 2:\nA separate note.',
  )
  const file = new File(
    [formatTranscript(transcript, 'json')],
    'chat-transcript.json',
  )
  expect(await readTranscript(file)).toEqual(transcript)
})

it('round-trips standalone summaries without any messages', async () => {
  const transcript = {
    messages: [],
    summaries: [{ id: 'a', content: 'Notes', messageIds: [] }],
  }
  const file = new File([formatTranscript(transcript, 'json')], 'chat.json')
  expect(await readTranscript(file)).toEqual(transcript)
  expect(formatTranscript(transcript, 'txt')).toBe('Summary 1:\nNotes')
})

it('assigns missing message IDs when reading older message-only exports', async () => {
  const file = new File(['[{"role":"user","content":"Hello"}]'], 'chat.json')
  expect(await readTranscript(file)).toEqual({
    messages: [{ id: expect.any(String), role: 'user', content: 'Hello' }],
    summaries: [],
  })
})

it.each([
  'not json',
  '{}',
  '[]',
  '[{"role":"other","content":"Hello"}]',
  '[{"role":"assistant","content":"Image","imageReferences":[3]}]',
  '[{"role":"assistant","content":"Image","imageDetails":{}}]',
  '[{"id":1,"role":"user","content":"Hi"},{"id":1,"role":"assistant","content":"Hi"}]',
])('rejects invalid transcript %s', async (json) => {
  await expect(readTranscript(new File([json], 'chat.json'))).rejects.toThrow()
})

it.each([
  { id: 'a', content: 'Duplicate summary ID', messageIds: [] },
  { id: 'b', content: 'Already assigned', messageIds: [1] },
  { id: 'b', content: 'Unknown message', messageIds: [2] },
  { id: 'b', content: 'Image message', messageIds: [3] },
  { id: 'b', content: '   ', messageIds: [] },
  { id: 'b', content: 'Missing links' },
  {
    id: 'b',
    content: 'Invalid model',
    messageIds: [],
    details: { modelId: 'bad' },
  },
])('rejects malformed summaries or links ($content)', async (summary) => {
  const json = JSON.stringify({
    messages: [
      { id: 1, role: 'user', content: 'Question' },
      {
        id: 3,
        role: 'assistant',
        content: 'Image',
        imageDetails: { prompt: 'Lake' },
      },
    ],
    summaries: [{ id: 'a', content: 'Original', messageIds: [1] }, summary],
  })
  await expect(readTranscript(new File([json], 'chat.json'))).rejects.toThrow()
})

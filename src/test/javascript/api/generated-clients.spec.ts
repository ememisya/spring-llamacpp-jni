import { afterEach, expect, it, vi } from 'vitest'
import MockAdapter from 'axios-mock-adapter'
import { postEncoder } from '@/api/chat'
import { patchFeatureSlots } from '@/api/feature-slots'
import { getMemoryUsage } from '@/api/memory-usage'
import request from '@/utils/request'

const api = new MockAdapter(request)

afterEach(() => {
  api.reset()
  vi.unstubAllGlobals()
})

it('encodes turn IDs and sends the server header and abort signal for text inference', async () => {
  const path = '/chat/turns/turn%2Fone/encoders/3'
  api.onPost(path).reply(200, '{}')
  const { signal } = new AbortController()
  const body = {
    modelEntryId: null,
    chatParams: {
      batchSize: 32,
      contextSize: 128,
      uBatchSize: 16,
      maxTokens: 0,
      scratchPad: '',
      softLimit: 0,
      softLimitPenalty: 0,
      temperature: 1,
      minP: 0.05,
      topK: 50,
      bannedPhrases: [],
      repeatPenalty: 1,
      freqPenalty: 0,
      dynamicTemperature: 0,
      presencePenalty: 0,
      penaltyLastN: 64,
      dryMultiplier: 0,
      dryBase: 1.75,
      dryAllowedLength: 2,
      dryPenaltyLastN: 128,
      rngSeed: 42,
    },
    messages: [{ role: 'user' as const, content: 'Encode this' }],
  }

  await expect(
    postEncoder('turn/one', 3, body, 'server-id', { signal }),
  ).resolves.toBe('{}')
  expect(api.history.post[0]).toMatchObject({
    url: path,
    headers: { 'X-Chat-Server': 'server-id' },
    responseType: 'text',
    signal,
  })
  expect(JSON.parse(api.history.post[0]!.data)).toEqual(body)
})

it('uses the Spring PATCH media type and sends the operation array as the body', async () => {
  api.onPatch('/feature-slots').reply(200, { ttsModelId: null })
  const operations = [
    { op: 'replace' as const, path: '/ttsModelId', value: null },
  ]
  await expect(patchFeatureSlots(operations)).resolves.toEqual({
    ttsModelId: null,
  })
  const call = api.history.patch[0]!
  expect(call.headers?.['Content-Type']).toBe('application/json-patch+json')
  expect(JSON.parse(call.data)).toEqual(operations)
})

it('opens the Spring event-stream endpoint against the configured API base', () => {
  const eventSource = vi.fn(
    class {
      constructor(readonly url: string) {}
    },
  )
  vi.stubGlobal('EventSource', eventSource)
  const base = request.defaults.baseURL
  try {
    request.defaults.baseURL = 'https://api.example.test/v1/'
    getMemoryUsage()
    expect(eventSource).toHaveBeenCalledExactlyOnceWith(
      'https://api.example.test/v1/memory-usage/events',
      { withCredentials: true },
    )
  } finally {
    request.defaults.baseURL = base
  }
})

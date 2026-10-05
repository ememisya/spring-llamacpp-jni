import { expect, it } from 'vitest'
import MockAdapter from 'axios-mock-adapter'
import { growEncoderContext } from '@/utils/model-profile'
import request from '@/utils/request'

it('keeps a larger context saved by another client when growing a profile', async () => {
  const api = new MockAdapter(request)
  const url = '/model-entries/12/chat-params'
  api.onGet(url).replyOnce(200, { contextSize: 64 })
  api.onGet(url).replyOnce(200, { contextSize: 256 })
  api.onPatch(url).replyOnce(409)

  try {
    const { signal } = new AbortController()
    await expect(growEncoderContext(12, 128, signal)).resolves.toBe(256)
    expect(api.history.get).toHaveLength(2)
    expect(api.history.patch).toHaveLength(1)
    expect(JSON.parse(api.history.patch[0]!.data)).toEqual([
      { op: 'test', path: '/contextSize', value: 64 },
      { op: 'replace', path: '/contextSize', value: 128 },
    ])
  } finally {
    api.restore()
  }
})

import { AxiosError, AxiosHeaders } from 'axios'
import { expect, it, vi } from 'vitest'
import { renderSpeechClips } from '@/utils/speech-clips'
import { deferred } from './deferred'

it('uses a completion that arrives before a capacity response', async () => {
  const first = deferred<void>()
  const second = deferred<void>()
  const third = deferred<void>()
  const headers = new AxiosHeaders()
  const refusal = new AxiosError(
    'Speech capacity reached',
    undefined,
    undefined,
    undefined,
    {
      status: 429,
      statusText: 'Too Many Requests',
      data: JSON.stringify({ code: 'SPEECH_CAPACITY_REACHED' }),
      headers,
      config: { headers },
    },
  )
  const render = vi
    .fn<(index: number) => Promise<void>>()
    .mockReturnValueOnce(first.promise)
    .mockReturnValueOnce(second.promise)
    .mockReturnValueOnce(third.promise)
    .mockResolvedValueOnce(undefined)

  const finished = renderSpeechClips([0, 1, 2], 2, render)
  try {
    first.resolve()
    await vi.waitFor(() => expect(render.mock.calls).toEqual([[0], [1], [2]]))

    second.reject(refusal)
    await vi.waitFor(() =>
      expect(render.mock.calls).toEqual([[0], [1], [2], [1]]),
    )
  } finally {
    second.resolve()
    third.resolve()
  }
  await expect(finished).resolves.toEqual([])
})

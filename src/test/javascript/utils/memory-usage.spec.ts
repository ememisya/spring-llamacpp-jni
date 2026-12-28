import { expect, it, vi } from 'vitest'
import { subscribeToMemoryUsage } from '@/utils/memory-usage'

it('discards invalid memory events, recovers after interruption and closes the subscription', () => {
  let stream: EventSource
  const close = vi.fn()
  vi.stubGlobal(
    'EventSource',
    class {
      close = close
      constructor() {
        stream = this as unknown as EventSource
      }
    },
  )
  try {
    const readings: (number | null)[] = []
    const stop = subscribeToMemoryUsage((value) => readings.push(value))
    for (const data of [
      '{"usedBytes":4000}',
      '{"usedBytes":-1}',
      'invalid',
      'null',
    ])
      stream!.onmessage?.(new MessageEvent('message', { data }))
    stream!.onerror?.(new Event('error'))
    stream!.onmessage?.(
      new MessageEvent('message', { data: '{"usedBytes":2000}' }),
    )
    expect(readings).toEqual([4000, null, null, null, null, 2000])
    stop()
    expect(close).toHaveBeenCalledOnce()
  } finally {
    vi.unstubAllGlobals()
  }
})

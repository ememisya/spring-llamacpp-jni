import { it, expect } from 'vitest'
import { formatMemoryUsage } from '@/utils/memory'

it.each([
  [0, '0 B'],
  [2_500, '2.5 KB'],
  [2_500_000, '2.5 MB'],
  [2_500_000_000, '2.5 GB'],
  [2_500_000_000_000, '2.5 TB'],
])('formats %i bytes with an appropriate unit', (bytes, expected) => {
  expect(formatMemoryUsage(bytes, 'en')).toBe(expected)
})

import { getMemoryUsage } from '@/api/memory-usage'
import type { MemoryUsage } from '@/model/memory-usage'
import { isRecord, isSafeInteger } from '@/utils/json'

export function subscribeToMemoryUsage(
  onReading: (bytes: number | null) => void,
): () => void {
  const events = getMemoryUsage()
  events.onmessage = (event) => {
    try {
      const reading: Partial<MemoryUsage> | null = JSON.parse(event.data)
      const bytes = isRecord(reading) ? reading.usedBytes : null
      onReading(isSafeInteger(bytes) && bytes >= 0 ? bytes : null)
    } catch {
      onReading(null)
    }
  }
  events.onerror = () => onReading(null)
  return () => events.close()
}

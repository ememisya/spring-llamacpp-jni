// Generated from Java during Maven process-classes.

import { openEventSource } from '@/utils/api-transport'

/**
 * HTTP GET /v1/memory-usage/events
 * Java method: com.ememisya.llamacpp.controller.MemoryUsageController.getMemoryUsage
 */
export function getMemoryUsage(): EventSource {
  return openEventSource('/v1/memory-usage/events')
}

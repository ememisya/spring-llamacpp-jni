import axios from 'axios'
import { getChatParams, patchChatParams } from '@/api/model-entry'
import type { PatchOperation } from './json-patch'

export async function growEncoderContext(
  id: number,
  contextSize: number,
  signal: AbortSignal,
): Promise<number> {
  for (;;) {
    signal.throwIfAborted()
    const current = await getChatParams(id, { signal })
    if (current.contextSize >= contextSize) return current.contextSize
    const changes: PatchOperation[] = [
      { op: 'test', path: '/contextSize', value: current.contextSize },
      { op: 'replace', path: '/contextSize', value: contextSize },
    ]
    try {
      const updated = await patchChatParams(id, changes, { signal })
      return updated.contextSize
    } catch (error) {
      if (!axios.isAxiosError(error) || error.response?.status !== 409)
        throw error
    }
  }
}

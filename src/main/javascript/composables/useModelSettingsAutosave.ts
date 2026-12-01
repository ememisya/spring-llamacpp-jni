import { putChatParams } from '@/api/model-entry'
import type { ChatParams } from '@/types'

interface PendingSave {
  settings: ChatParams | null
  finished: Promise<void>
}

export function useModelSettingsAutosave(onError: (error: unknown) => void) {
  const saves = new Map<number, PendingSave>()

  function queueSave(modelId: number, settings: ChatParams) {
    const current = saves.get(modelId)
    if (current) {
      current.settings = settings
      return
    }

    const pending: PendingSave = {
      settings,
      finished: Promise.resolve().then(() =>
        savePendingSettings(modelId, pending),
      ),
    }
    saves.set(modelId, pending)
  }

  async function savePendingSettings(modelId: number, pending: PendingSave) {
    try {
      while (pending.settings !== null) {
        const settings = pending.settings
        pending.settings = null
        try {
          await putChatParams(modelId, settings)
        } catch (error: unknown) {
          // A newer snapshot includes the failed edit and can still be saved.
          if (pending.settings === null) onError(error)
        }
      }
    } finally {
      saves.delete(modelId)
    }
  }

  function waitForSave(modelId: number) {
    return saves.get(modelId)?.finished
  }

  function waitForSaves() {
    return Promise.all(Array.from(saves.values(), ({ finished }) => finished))
  }

  return { queueSave, waitForSave, waitForSaves }
}

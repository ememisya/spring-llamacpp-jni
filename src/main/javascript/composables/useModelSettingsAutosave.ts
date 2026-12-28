import { replaceFields } from '@/utils/json-patch'
import { patchChatParams } from '@/api/model-entry'
import type { ChatParams } from '@/domain'

interface PendingSave {
  settings: Partial<ChatParams> | null
  finished: Promise<void>
  failure?: { error: unknown }
}

export function useModelSettingsAutosave(onError: (error: unknown) => void) {
  const saves = new Map<number, PendingSave>()

  function queueSave(modelId: number, settings: Partial<ChatParams>) {
    const current = saves.get(modelId)
    if (current) {
      current.settings = { ...current.settings, ...settings }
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
          await patchChatParams(modelId, replaceFields(settings))
        } catch (error: unknown) {
          if (pending.settings === null) {
            pending.failure = { error }
            onError(error)
          } else {
            pending.settings = {
              ...settings,
              ...(pending.settings as Partial<ChatParams>),
            }
          }
        }
      }
    } finally {
      saves.delete(modelId)
    }
  }

  function waitForSave(modelId: number, rejectOnFailure = false) {
    const pending = saves.get(modelId)
    if (!pending || !rejectOnFailure) return pending?.finished
    return pending.finished.then(() => {
      if (pending.failure) throw pending.failure.error
    })
  }

  function waitForSaves() {
    return Promise.all(Array.from(saves.keys(), (id) => waitForSave(id, true)))
  }

  return { queueSave, waitForSave, waitForSaves }
}

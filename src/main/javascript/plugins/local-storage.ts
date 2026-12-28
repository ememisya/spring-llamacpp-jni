import type { SummaryPause, useChatStore } from '@/store/chatStore'
import type { useModelCatalogStore } from '@/store/modelCatalogStore'
import type { ChatMessage, ModelChatSettings } from '@/types'
import type { ChatSummary } from '@/utils/chat-summary'
import { isChatMessage, isChatSummary } from '@/utils/transcript-import'
import {
  isFiniteNumber,
  isRecord,
  isSafeInteger,
  isStringList,
} from '@/utils/json'

import { withoutMessageMedia } from '@/types/chat-message'
import { workspaceKey } from '@/utils/workspace'

interface StoredChat extends Partial<ModelChatSettings> {
  chatList?: ChatMessage[]
  summaries?: ChatSummary[]
  summaryPause?: SummaryPause | null
  selectedModelId?: number | null
}

/** Persists the transcript and local model settings. */
export function persistChatStores(
  chat: ReturnType<typeof useChatStore>,
  catalog: ReturnType<typeof useModelCatalogStore>,
): void {
  const storageKey = workspaceKey('spring-llamacpp-jni')
  try {
    const json = localStorage.getItem(storageKey)
    const saved: unknown = json ? JSON.parse(json) : null
    if (isRecord(saved)) {
      if (Array.isArray(saved.chatList))
        chat.messages = saved.chatList.filter(isChatMessage)
      if (Array.isArray(saved.summaries)) {
        for (const entry of saved.summaries) {
          if (isChatSummary(entry)) chat.addSummary(entry)
        }
      }
      const pause = saved.summaryPause
      if (
        isRecord(pause) &&
        isSafeInteger(pause.modelId) &&
        isSafeInteger(pause.triggerPercent)
      ) {
        chat.summaryPause = {
          modelId: pause.modelId,
          triggerPercent: pause.triggerPercent,
        }
      }
      if (
        saved.selectedModelId === null ||
        isSafeInteger(saved.selectedModelId)
      ) {
        catalog.selectedModelId = saved.selectedModelId
      }
      for (const [key, defaultValue] of Object.entries(catalog.modelSettings)) {
        const value = saved[key]
        if (
          (typeof defaultValue === 'number' && isFiniteNumber(value)) ||
          (typeof defaultValue === 'string' && typeof value === 'string') ||
          (Array.isArray(defaultValue) && isStringList(value))
        ) {
          Object.assign(catalog.modelSettings, { [key]: value })
        }
      }
    }
  } catch (error) {
    console.debug('Could not load state from localStorage', error)
  }

  function save(): void {
    const chatList = chat.messages.map(withoutMessageMedia)
    const stored: StoredChat = {
      ...catalog.modelSettings,
      selectedModelId: catalog.selectedModelId,
      chatList,
      summaries: chat.summaries,
      summaryPause: chat.summaryPause,
    }
    try {
      localStorage.setItem(storageKey, JSON.stringify(stored))
    } catch (error) {
      console.debug('Could not save state to localStorage', error)
    }
  }

  // Save mutations before a reload can resume the pending turn from sessionStorage.
  chat.$subscribe(save, { detached: true, flush: 'sync' })
  catalog.$subscribe(save, { detached: true, flush: 'sync' })
}

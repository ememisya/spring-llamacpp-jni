import type { SummaryPause, useChatStore } from '@/store/chatStore'
import type { useModelCatalogStore } from '@/store/modelCatalogStore'
import type { ChatMessage, ModelChatSettings } from '@/types'
import type { ChatSummary } from '@/utils/chat-summary'
import {
  isFiniteNumber,
  isRecord,
  isSafeInteger,
  isStringList,
} from '@/utils/json'

const storageKey = 'spring-llamacpp-jni'

interface StoredChat extends Partial<ModelChatSettings> {
  chatList?: ChatMessage[]
  summaries?: ChatSummary[]
  summaryPause?: SummaryPause | null
  selectedModelId?: number | null
}

function isScoreMap(value: unknown): boolean {
  return isRecord(value) && Object.values(value).every(isFiniteNumber)
}

function isChatMessage(value: unknown): value is ChatMessage {
  if (!isRecord(value)) return false
  const { id, role, content, audio, imageDetails, emotion, sentenceEmotions } =
    value
  return (
    typeof content === 'string' &&
    (role === 'assistant' || role === 'user' || role === 'system') &&
    (id === undefined || typeof id === 'string' || isSafeInteger(id)) &&
    (audio === undefined || isStringList(audio)) &&
    (imageDetails === undefined ||
      (isRecord(imageDetails) && typeof imageDetails.prompt === 'string')) &&
    (emotion === undefined || isScoreMap(emotion)) &&
    (sentenceEmotions === undefined ||
      (Array.isArray(sentenceEmotions) &&
        sentenceEmotions.every(
          (entry: unknown) =>
            isRecord(entry) &&
            isSafeInteger(entry.start) &&
            isSafeInteger(entry.end) &&
            isScoreMap(entry.scores),
        )))
  )
}

/** Persists the transcript and local model settings. */
export function persistChatStores(
  chat: ReturnType<typeof useChatStore>,
  catalog: ReturnType<typeof useModelCatalogStore>,
): void {
  try {
    const json = localStorage.getItem(storageKey)
    const saved: unknown = json ? JSON.parse(json) : null
    if (isRecord(saved)) {
      if (Array.isArray(saved.chatList))
        chat.messages = saved.chatList.filter(isChatMessage)
      if (Array.isArray(saved.summaries)) {
        for (const entry of saved.summaries as unknown[]) {
          if (!isRecord(entry)) continue
          const { id, content, messageIds } = entry
          if (
            typeof id !== 'string' ||
            typeof content !== 'string' ||
            !content.trim() ||
            !Array.isArray(messageIds)
          )
            continue
          chat.addSummary({
            id,
            content,
            messageIds: messageIds.filter(
              (item: unknown) =>
                typeof item === 'string' || isSafeInteger(item),
            ),
          })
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
    const chatList = chat.messages.map((message) => {
      const copy = { ...message }
      delete copy.audio
      delete copy.imagePng
      delete copy.imageReferences
      return copy
    })
    const snapshot: StoredChat = {
      ...catalog.modelSettings,
      selectedModelId: catalog.selectedModelId,
      chatList,
      summaries: chat.summaries,
      summaryPause: chat.summaryPause,
    }
    try {
      localStorage.setItem(storageKey, JSON.stringify(snapshot))
    } catch (error) {
      console.debug('Could not save state to localStorage', error)
    }
  }

  // Save mutations before a reload can resume the pending turn from sessionStorage.
  chat.$subscribe(save, { detached: true, flush: 'sync' })
  catalog.$subscribe(save, { detached: true, flush: 'sync' })
}

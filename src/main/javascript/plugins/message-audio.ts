import type { useChatStore } from '@/store/chatStore'
import type { ChatMessage } from '@/types'
import { isStringList } from '@/utils/json'

const databaseName = 'spring-llamacpp-jni-audio'
const storeName = 'message-audio'

type MessageId = NonNullable<ChatMessage['id']>
type AudioTrack = NonNullable<ChatMessage['audio']>

let connection: Promise<IDBDatabase> | undefined

function openDatabase() {
  connection ??= new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open(databaseName, 1)
    request.onupgradeneeded = () => {
      request.result.createObjectStore(storeName)
    }
    request.onsuccess = () => {
      const database = request.result
      database.onversionchange = () => {
        database.close()
        connection = undefined
      }
      resolve(database)
    }
    request.onerror = () => reject(request.error)
  }).catch((error: unknown) => {
    connection = undefined
    throw error
  })
  return connection
}

async function transact<T>(
  operation: (audioStore: IDBObjectStore) => T,
): Promise<T> {
  const database = await openDatabase()
  return new Promise((resolve, reject) => {
    const transaction = database.transaction(storeName, 'readwrite')
    transaction.onabort = () => reject(transaction.error)
    try {
      const result = operation(transaction.objectStore(storeName))
      transaction.oncomplete = () => resolve(result)
    } catch (error) {
      transaction.abort()
      reject(error)
    }
  })
}

export async function cacheMessageAudio(
  id: MessageId,
  audio: AudioTrack,
): Promise<void> {
  if (typeof indexedDB === 'undefined') return
  await transact((audioStore) => audioStore.put(audio, id)).catch(reportError)
}

function reportError(error: unknown) {
  console.debug('Could not access saved message audio', error)
}

export function restoreCachedMessageAudio(
  chat: ReturnType<typeof useChatStore>,
): void {
  if (typeof indexedDB === 'undefined') return

  async function restoreTracks() {
    const messages = new Map<MessageId, ChatMessage>()
    for (const message of chat.messages) {
      if (message.role === 'assistant' && message.id != null)
        messages.set(message.id, message)
    }

    const requests = await transact((audioStore) => {
      if (messages.size === 0) {
        audioStore.clear()
        return []
      }
      const keys = audioStore.getAllKeys()
      keys.onsuccess = () => {
        for (const key of keys.result) {
          if (!messages.has(key as MessageId)) audioStore.delete(key)
        }
      }
      return Array.from(messages.keys(), (id) => ({
        id,
        request: audioStore.get(id),
      }))
    })
    const currentMessages = new Set(chat.messages)
    const tracks = new Map<MessageId, AudioTrack>()
    for (const { id, request } of requests) {
      const message = messages.get(id)
      const audio: unknown = request.result
      if (
        message &&
        currentMessages.has(message) &&
        isStringList(audio) &&
        audio.length
      ) {
        tracks.set(id, audio)
      }
    }
    if (tracks.size) chat.restoreMessageAudio(tracks)
  }

  void restoreTracks().catch(reportError)

  chat.$onAction(({ name, args, after }) => {
    if (name === 'deleteMessage') {
      after(
        () =>
          void transact((audioStore) => audioStore.delete(args[0])).catch(
            reportError,
          ),
      )
    } else if (name === 'clearChat' || name === 'restoreTranscript') {
      after(
        () =>
          void transact((audioStore) => audioStore.clear()).catch(reportError),
      )
    }
  }, true)
}

import type { useChatStore } from '@/store/chatStore'
import type { ChatMessage } from '@/types'
import { isRecord, isStringList } from '@/utils/json'

import { workspaceKey } from '@/utils/workspace'
const databaseName = 'spring-llamacpp-jni-audio'
const storeName = 'message-audio'

type MessageId = NonNullable<ChatMessage['id']>
type AudioTrack = NonNullable<ChatMessage['audio']>
interface ImageMedia {
  imagePng: string
  imageReferences?: string[]
}

let connection: { name: string; database: Promise<IDBDatabase> } | undefined

function openDatabase() {
  const name = workspaceKey(databaseName)
  if (connection?.name === name) return connection.database
  // An in-place session change must never reuse another user's media store.
  void connection?.database.then((previous) => previous.close(), reportError)
  const opening = new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open(name, 1)
    request.onupgradeneeded = () => {
      request.result.createObjectStore(storeName)
    }
    request.onsuccess = () => {
      const database = request.result
      database.onversionchange = () => {
        database.close()
        if (connection?.database === opening) connection = undefined
      }
      resolve(database)
    }
    request.onerror = () => reject(request.error)
  }).catch((error: unknown) => {
    if (connection?.database === opening) connection = undefined
    throw error
  })
  connection = { name, database: opening }
  return opening
}

async function transact<T>(
  operation: (store: IDBObjectStore) => T,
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

export async function cacheMessageMedia(
  id: MessageId,
  media: AudioTrack | ImageMedia,
): Promise<void> {
  if (typeof indexedDB === 'undefined') return
  await transact((store) => store.put(media, id)).catch(reportError)
}

function reportError(error: unknown) {
  console.debug('Could not access saved message media', error)
}

export function restoreCachedMessageMedia(
  chat: ReturnType<typeof useChatStore>,
): void {
  if (typeof indexedDB === 'undefined') return

  async function restoreMedia() {
    const messages = new Map<MessageId, ChatMessage>()
    for (const message of chat.messages) {
      if (message.role !== 'system' && message.id != null)
        messages.set(message.id, message)
    }

    const requests = await transact((store) => {
      if (messages.size === 0) {
        store.clear()
        return []
      }
      const keys = store.getAllKeys()
      keys.onsuccess = () => {
        for (const key of keys.result) {
          if (!messages.has(key as MessageId)) store.delete(key)
        }
      }
      return Array.from(messages.keys(), (id) => ({
        id,
        request: store.get(id),
      }))
    })
    const currentMessages = new Set(chat.messages)
    const tracks = new Map<MessageId, AudioTrack>()
    for (const { id, request } of requests) {
      const message = messages.get(id)
      if (!message || !currentMessages.has(message)) continue
      const cached: unknown = request.result
      // Earlier versions cached only the PNG.
      const media = typeof cached === 'string' ? { imagePng: cached } : cached
      if (isStringList(media) && media.length && !message.audio?.length) {
        tracks.set(id, media)
      } else if (
        isRecord(media) &&
        typeof media.imagePng === 'string' &&
        media.imagePng.startsWith('iVBORw0KGgo')
      ) {
        message.imagePng = media.imagePng
        if (isStringList(media.imageReferences))
          message.imageReferences = media.imageReferences
      }
    }
    if (tracks.size) chat.restoreMessageAudio(tracks)
  }

  void restoreMedia().catch(reportError)

  chat.$onAction(({ name, args, after }) => {
    if (name === 'deleteMessage') {
      after(
        () =>
          void transact((store) => store.delete(args[0])).catch(reportError),
      )
    } else if (name === 'replaceTranscript' || name === 'restoreTranscript') {
      after(
        () =>
          void transact((store) => {
            store.clear()
            for (const {
              id,
              imagePng,
              imageReferences,
              audio,
            } of chat.messages) {
              if (id == null) continue
              // IndexedDB cannot clone reactive arrays.
              if (imagePng) {
                store.put(
                  { imagePng, imageReferences: imageReferences?.slice() },
                  id,
                )
              } else if (audio?.length) {
                store.put(audio.slice(), id)
              }
            }
          }).catch(reportError),
      )
    }
  }, true)
}

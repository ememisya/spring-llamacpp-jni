import type { Store } from 'vuex'
import * as T from '@/store/chat.types'
import type { ChatMessage, ChatStoreState } from '@/types'

const databaseName = 'spring-llamacpp-jni-audio'
const storeName = 'message-audio'

type MessageId = NonNullable<ChatMessage['id']>
type AudioTrack = NonNullable<ChatMessage['audio']>

export function messageAudioPlugin(store: Store<ChatStoreState>) {
  if (typeof indexedDB === 'undefined') return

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
    mode: IDBTransactionMode,
    operation: (audioStore: IDBObjectStore) => T,
  ): Promise<T> {
    const database = await openDatabase()
    return new Promise((resolve, reject) => {
      const transaction = database.transaction(storeName, mode)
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

  function putTrack(audioStore: IDBObjectStore, { id, audio }: ChatMessage) {
    if (id == null || !audio?.length) return
    audioStore.put(Array.isArray(audio) ? [...audio] : audio, id)
  }

  function reportError(error: unknown) {
    console.debug('Could not access saved message audio', error)
  }

  async function restoreTracks() {
    const messages = new Map<MessageId, ChatMessage>()
    for (const message of store.state.chatList) {
      if (message.role === 'assistant' && message.id != null && !message.audio)
        messages.set(message.id, message)
    }
    if (messages.size === 0) return

    const requests = await transact('readonly', (audioStore) =>
      Array.from(messages.keys(), (id) => ({
        id,
        request: audioStore.get(id),
      })),
    )
    const currentMessages = new Set(store.state.chatList)
    const tracks = new Map<MessageId, AudioTrack>()
    for (const { id, request } of requests) {
      const message = messages.get(id)
      if (message && currentMessages.has(message) && request.result?.length) {
        tracks.set(id, request.result)
      }
    }
    if (tracks.size) store.commit(T.RESTORE_MESSAGE_AUDIO, tracks)
  }

  void restoreTracks().catch(reportError)

  store.subscribe(({ type, payload }, state) => {
    if (type === T.ADD_MESSAGE && payload.id != null && payload.audio?.length) {
      void transact('readwrite', (audioStore) =>
        putTrack(audioStore, payload),
      ).catch(reportError)
    } else if (type === T.DELETE_MESSAGE && payload.id != null) {
      void transact('readwrite', (audioStore) =>
        audioStore.delete(payload.id),
      ).catch(reportError)
    } else if (type === T.CLEAR_CHAT || type === T.SET_STATE_FROM_REQUEST) {
      const messages = [...state.chatList]
      void transact('readwrite', (audioStore) => {
        audioStore.clear()
        for (const message of messages) putTrack(audioStore, message)
      }).catch(reportError)
    }
  })
}

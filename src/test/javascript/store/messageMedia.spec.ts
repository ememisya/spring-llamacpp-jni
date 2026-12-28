import { IDBFactory } from 'fake-indexeddb'
import { createPinia, disposePinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import {
  cacheMessageMedia,
  restoreCachedMessageMedia,
} from '@/plugins/message-media'
import { useChatStore } from '@/store/chatStore'
import { identity } from '@/utils/workspace'

const png = 'iVBORw0KGgo='
const audio = ['data:audio/wav;base64,AQI=']
let pinia: ReturnType<typeof createPinia>
beforeEach(() => {
  vi.stubGlobal('indexedDB', new IDBFactory())
  identity.value = { id: crypto.randomUUID(), username: 'First' }
  pinia = createPinia()
  setActivePinia(pinia)
})
afterEach(() => {
  identity.value = undefined
  disposePinia(pinia)
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

it('does not read a previous workspace cache when a new owner uses the same message ids', async () => {
  const original = identity.value
  await cacheMessageMedia(1, audio)
  identity.value = { id: crypto.randomUUID(), username: 'Second' }
  await cacheMessageMedia(1, ['second'])
  identity.value = original
  const chat = useChatStore()
  chat.messages = [{ id: 1, role: 'assistant', content: 'Hello' }]
  restoreCachedMessageMedia(chat)
  await vi.waitFor(() => expect(chat.messages[0].audio).toEqual(audio))
})

it('restores images, references and audio by id and removes deleted or unreferenced media', async () => {
  await cacheMessageMedia(3, ['orphan'])
  await cacheMessageMedia(1, audio)
  await cacheMessageMedia('art', { imagePng: png, imageReferences: ['ref'] })
  const chat = useChatStore()
  const text = { id: 1, role: 'assistant' as const, content: 'Hello' }
  const image = { id: 'art', role: 'assistant' as const, content: 'Image' }
  chat.messages = [{ ...text }, { ...image }]
  restoreCachedMessageMedia(chat)
  await vi.waitFor(() => expect(chat.messages[0].audio).toEqual(audio))
  expect(chat.messages[1]).toMatchObject({
    imagePng: png,
    imageReferences: ['ref'],
  })
  chat.deleteMessage(1)
  await cacheMessageMedia(4, ['keep'])
  chat.messages = [{ ...text }, { ...text, id: 3 }, { ...text, id: 4 }]
  restoreCachedMessageMedia(chat)
  await vi.waitFor(() => expect(chat.messages[2].audio).toEqual(['keep']))
  expect(chat.messages[0].audio).toBeUndefined()
  expect(chat.messages[1].audio).toBeUndefined()
})

it('persists replacement media without sharing reactive arrays or overwriting newer audio', async () => {
  const chat = useChatStore()
  restoreCachedMessageMedia(chat)
  chat.replaceTranscript({
    messages: [
      { id: 1, role: 'assistant', content: 'Reply', audio: [...audio] },
      {
        id: 2,
        role: 'assistant',
        content: 'Image',
        imagePng: png,
        imageReferences: ['initial'],
      },
    ],
    summaries: [],
  })
  await cacheMessageMedia(3, audio)
  chat.messages = [
    { id: 1, role: 'assistant', content: 'Reply', audio: ['replaced'] },
    { id: 2, role: 'assistant', content: 'Image' },
    { id: 3, role: 'user', content: 'Hi' },
  ]
  restoreCachedMessageMedia(chat)
  await vi.waitFor(() => expect(chat.messages[2].audio).toEqual(audio))
  expect(chat.messages[1].imageReferences).toEqual(['initial'])
  expect(chat.messages[0].audio).toEqual(['replaced'])
})

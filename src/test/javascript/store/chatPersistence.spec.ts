import { disposePinia } from 'pinia'
import { expect, it } from 'vitest'
import { createChatPinia } from '@/store'
import { useChatStore } from '@/store/chatStore'
import { useModelCatalogStore } from '@/store/modelCatalogStore'

it('restores a Vuex-era browser snapshot and keeps transient data out of Pinia saves', () => {
  const storageKey = 'spring-llamacpp-jni'
  const scoredReply = {
    id: 7,
    role: 'assistant' as const,
    content: 'Hello.',
    sentenceEmotions: [{ start: 0, end: 6, scores: { joy: 42 } }],
  }
  localStorage.setItem(
    storageKey,
    JSON.stringify({
      chatList: [scoredReply, { role: 'assistant', content: 123 }],
      selectedModelId: 12,
      uBatchSize: 256,
      batchSize: 'invalid',
      systemMessage: 'Keep replies short.',
      requestPending: true,
      models: [{ id: 12 }],
    }),
  )

  const pinia = createChatPinia()
  try {
    const chat = useChatStore(pinia)
    const catalog = useModelCatalogStore(pinia)
    expect(chat.messages).toEqual([scoredReply])
    expect(chat.requestPending).toBe(false)
    expect(catalog.models).toEqual([])
    expect(catalog.selectedModelId).toBe(12)
    expect(catalog.modelSettings).toMatchObject({
      uBatchSize: 256,
      batchSize: 4096,
      systemMessage: 'Keep replies short.',
    })

    chat.requestPending = true
    chat.restoreMessageAudio(new Map([[7, ['data:audio/wav;base64,AAA=']]]))
    catalog.modelSettings.scratchPad = 'A note.'
    const saved = JSON.parse(localStorage.getItem(storageKey)!)
    expect(saved).toMatchObject({
      chatList: [scoredReply],
      selectedModelId: 12,
      uBatchSize: 256,
      scratchPad: 'A note.',
    })
    expect(saved.chatList[0]).not.toHaveProperty('audio')
    expect(saved).not.toHaveProperty('requestPending')
    expect(saved).not.toHaveProperty('models')
  } finally {
    disposePinia(pinia)
    localStorage.removeItem(storageKey)
  }
})

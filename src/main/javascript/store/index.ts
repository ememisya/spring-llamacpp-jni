import { createPinia } from 'pinia'
import { persistChatStores } from '@/plugins/local-storage'
import { restoreCachedMessageMedia } from '@/plugins/message-media'
import { useChatStore } from './chatStore'
import { useModelCatalogStore } from './modelCatalogStore'

export function createChatPinia() {
  const pinia = createPinia()
  attachChatPersistence(pinia)
  return pinia
}

export function attachChatPersistence(pinia?: ReturnType<typeof createPinia>) {
  const chat = useChatStore(pinia)
  const catalog = useModelCatalogStore(pinia)
  persistChatStores(chat, catalog)
  restoreCachedMessageMedia(chat)
}

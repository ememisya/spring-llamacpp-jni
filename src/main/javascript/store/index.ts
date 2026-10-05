import { createPinia } from 'pinia'
import { persistChatStores } from '@/plugins/local-storage'
import { restoreCachedMessageAudio } from '@/plugins/message-audio'
import { useChatStore } from './chatStore'
import { useModelCatalogStore } from './modelCatalogStore'

export function createChatPinia() {
  const pinia = createPinia()
  const chat = useChatStore(pinia)
  const catalog = useModelCatalogStore(pinia)
  persistChatStores(chat, catalog)
  restoreCachedMessageAudio(chat)
  return pinia
}

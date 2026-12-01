import { ChatStoreState } from '@/types'
import { InjectionKey } from 'vue'
import { createStore, Store } from 'vuex'
import { localStoragePlugin } from '../plugins/local-storage'
import { messageAudioPlugin } from '../plugins/message-audio'
import { ChatStore } from './chatStore'

export const key: InjectionKey<Store<ChatStoreState>> = Symbol()

export const store = createStore<ChatStoreState>({
  ...ChatStore,
  plugins: [localStoragePlugin, messageAudioPlugin],
})

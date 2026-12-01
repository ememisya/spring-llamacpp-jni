import { Store } from 'vuex'
import type { ChatStoreState } from '../types' // Adjust path to your state interface

export const localStoragePlugin = (store: Store<ChatStoreState>) => {
  const STORAGE_KEY = 'spring-llamacpp-jni'

  const savedState = localStorage.getItem(STORAGE_KEY)
  if (savedState) {
    try {
      const restoredState = JSON.parse(savedState)
      delete restoredState.applicationConfig
      delete restoredState.models
      delete restoredState.requestPending
      store.replaceState(Object.assign({}, store.state, restoredState))
    } catch (e) {
      console.debug('Could not load state from localStorage', e)
    }
  }

  store.subscribe((mutation, state) => {
    const stateToSave = { ...state } as Partial<typeof state>
    delete stateToSave.requestPending
    delete stateToSave.models
    stateToSave.chatList = state.chatList.map((message) => {
      const persistedMessage = { ...message }
      delete persistedMessage.audio
      return persistedMessage
    })
    localStorage.setItem(STORAGE_KEY, JSON.stringify(stateToSave))
  })
}

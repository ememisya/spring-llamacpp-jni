import { Store } from 'vuex'
import type { ChatState } from '../types' // Adjust path to your state interface

export const localStoragePlugin = (store: Store<ChatState>) => {
  const STORAGE_KEY = 'spring-llamacpp-jni'

  const savedState = localStorage.getItem(STORAGE_KEY)
  if (savedState) {
    try {
      const restoredState = JSON.parse(savedState)
      delete restoredState.applicationConfig
      store.replaceState(Object.assign({}, store.state, restoredState))
    } catch (e) {
      console.debug('Could not load state from localStorage', e)
    }
  }

  store.subscribe((mutation, state) => {
    const stateToSave = { ...state } as Partial<typeof state>
    delete stateToSave.requestPending
    delete stateToSave.applicationConfig
    stateToSave.chatList = state.chatList.map((message) => {
      const persistedMessage = { ...message }
      delete persistedMessage.audio
      return persistedMessage
    })
    localStorage.setItem(STORAGE_KEY, JSON.stringify(stateToSave))
  })
}

import { ref } from 'vue'
import type { StatePreferences } from '@/domain'

export interface Identity {
  id: string
  username: string
}

export const identity = ref<Identity>()
export const profile = ref<
  Pick<
    StatePreferences,
    'displayName' | 'assistantName' | 'userAvatar' | 'assistantAvatar'
  >
>({})

export function workspaceKey(key: string) {
  return identity.value ? `${key}:${identity.value.id}` : key
}

export function restoreProfile(saved?: StatePreferences | null) {
  profile.value = {
    ...(saved?.displayName && { displayName: saved.displayName }),
    ...(saved?.assistantName && { assistantName: saved.assistantName }),
    ...(saved?.userAvatar && { userAvatar: saved.userAvatar }),
    ...(saved?.assistantAvatar && { assistantAvatar: saved.assistantAvatar }),
  }
}

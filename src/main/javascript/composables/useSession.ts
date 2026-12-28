import { ref, watch, onBeforeUnmount } from 'vue'
import axios from 'axios'
import { useI18n } from 'vue-i18n'
import { showSnackbar } from './useSnackbar'
import type { DraftReference, StatePreferences } from '@/domain'
import { withoutMessageMedia } from '@/types/chat-message'
import type { ChatTranscript, ModelChatSettings } from '@/types'
import type { SummaryPause } from '@/store/chatStore'
import { useChatStore } from '@/store/chatStore'
import { useModelCatalogStore } from '@/store/modelCatalogStore'
import { attachChatPersistence } from '@/store'
import { type PendingTurn, saveChatTurn } from '@/utils/chat-turn'
import {
  identity,
  restoreProfile,
  workspaceKey,
  type Identity,
} from '@/utils/workspace'
import request, {
  isBackendUnavailable,
  isRequestTimeout,
} from '@/utils/request'

export interface BrowserSnapshot extends ChatTranscript {
  pending: PendingTurn | null
  selectedModelId: number | null
  modelSettings: ModelChatSettings
  summaryPause: SummaryPause | null
  preferences: StatePreferences
  draftReferences: DraftReference[]
}

export const ready = ref(false)
export const checking = ref(false)
export const sessionFailed = ref(false)
let draft: Pick<BrowserSnapshot, 'preferences' | 'draftReferences'> | undefined

export function takeSessionDraft() {
  const saved = draft
  draft = undefined
  return saved
}

export async function enterSession(username?: string) {
  if (checking.value) return
  checking.value = true
  sessionFailed.value = false
  try {
    const { data } =
      username === undefined
        ? await request.get<Identity | null>('session')
        : await request.post<Identity>('session', { username })
    if (!data) return
    identity.value = data
    request.defaults.headers.common['X-Workspace'] = data.id
    const response = await request.get<BrowserSnapshot | null>(
      'session/browser',
    )
    const chat = useChatStore()
    const catalog = useModelCatalogStore()
    const key = workspaceKey('spring-llamacpp-jni')
    let local = false
    try {
      local = username === undefined && !!localStorage.getItem(key)
    } catch {
      // A private browser can still use the server copy.
    }
    attachChatPersistence()
    if (response.data) {
      const saved = response.data
      draft = {
        preferences: saved.preferences,
        draftReferences: saved.draftReferences,
      }
      restoreProfile(saved.preferences)
      if (!local) {
        saveChatTurn(saved.pending ?? null)
        chat.replaceTranscript({
          messages: saved.messages,
          summaries: saved.summaries,
        })
        chat.summaryPause = saved.summaryPause
        catalog.selectedModelId = saved.selectedModelId
        catalog.modelSettings = saved.modelSettings
      }
    }
    ready.value = true
  } catch {
    sessionFailed.value = true
  } finally {
    checking.value = false
  }
}

let ending = false
export function leaveSession() {
  if (ending || !identity.value) return
  ending = true
  ready.value = false
  try {
    localStorage.removeItem(workspaceKey('spring-llamacpp-jni'))
    sessionStorage.removeItem(workspaceKey('spring-llamacpp-jni-chat-turn'))
    sessionStorage.removeItem(
      workspaceKey('spring-llamacpp-jni-chat-turn-expanded-preview'),
    )
    if (typeof indexedDB !== 'undefined')
      indexedDB.deleteDatabase(workspaceKey('spring-llamacpp-jni-audio'))
  } finally {
    window.location.reload()
  }
}

export async function endSession() {
  if (!ready.value) return
  try {
    await request.delete('session')
    leaveSession()
  } catch {
    sessionFailed.value = true
  }
}

/** Coalesce edits, keeping only the newest pending snapshot while a previous PUT is in flight. */
export function useBrowserSync(capture: () => BrowserSnapshot | undefined) {
  const chat = useChatStore()
  let transcriptRevision = 0
  let transferred = -1
  watch(
    [() => chat.messages, () => chat.summaries],
    () => transcriptRevision++,
    { deep: true },
  )
  let active = false
  let dirty = false
  let warned = false
  let compact = false
  let retries = 0
  let stopped = false
  let timer: ReturnType<typeof setTimeout> | undefined
  const { t } = useI18n()

  // Only the transient handoff may omit generated media. The local transcript
  // and the explicit Save State request always retain the original bytes.
  async function upload(snapshot: BrowserSnapshot, changed: boolean) {
    const { messages, summaries, ...settings } = snapshot
    const put = (data: unknown) =>
      request.put('session/browser', data, {
        timeout: 30000,
        headers: { 'Content-Type': 'application/json' },
      })
    if (!changed) {
      await put(settings)
      return
    }
    if (!messages.length) compact = false
    // Base64 is ASCII. Avoid building a second copy of a large media library.
    const limit = 32 * 1024 * 1024
    const mediaSize = messages.reduce(
      (total, message) =>
        total +
        (message.imagePng?.length ?? 0) +
        (message.audio?.reduce((n, clip) => n + clip.length, 0) ?? 0) +
        (message.imageReferences?.reduce((n, ref) => n + ref.length, 0) ?? 0),
      0,
    )
    if (!compact && mediaSize < limit) {
      const payload = JSON.stringify(snapshot)
      if (new Blob([payload]).size <= limit) {
        try {
          await put(payload)
          return
        } catch (error) {
          if (!axios.isAxiosError(error) || error.response?.status !== 413)
            throw error
        }
      }
    }
    const text = messages.map(withoutMessageMedia)
    await put({ ...settings, messages: text, summaries })
    if (!compact) showSnackbar(t('sessionSyncCompact'), 'info', 5000)
    compact = true
  }

  async function publish() {
    if (active || !dirty || !ready.value || stopped) return
    clearTimeout(timer)
    active = true
    try {
      while (dirty && ready.value && !stopped) {
        dirty = false
        const snapshot = capture()
        if (!snapshot) return
        const revision = transcriptRevision
        await upload(snapshot, revision !== transferred)
        transferred = revision
        retries = 0
        warned = false
      }
    } catch (error) {
      if (!ready.value || stopped) return
      if (isBackendUnavailable(error) || isRequestTimeout(error)) {
        dirty = true
        clearTimeout(timer)
        timer = setTimeout(publish, Math.min(30000, 1500 * 2 ** retries++))
        if (retries < 3) return
      }
      if (!warned) showSnackbar(t('sessionSyncFailed'), 'warning', 4500)
      warned = true
    } finally {
      active = false
    }
  }

  watch(
    capture,
    (value) => {
      if (!value || !ready.value) return
      dirty = true
      clearTimeout(timer)
      timer = setTimeout(publish, 450)
    },
    { deep: true },
  )
  window.addEventListener('online', publish)
  onBeforeUnmount(() => {
    stopped = true
    clearTimeout(timer)
    window.removeEventListener('online', publish)
  })
}

import { flushPromises, mount } from '@vue/test-utils'
import MockAdapter from 'axios-mock-adapter'
import { createPinia, disposePinia, setActivePinia } from 'pinia'
import { nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ready, useBrowserSync } from '@/composables/useSession'
import { snackbarState } from '@/composables/useSnackbar'
import { useChatStore } from '@/store/chatStore'
import { useModelCatalogStore } from '@/store/modelCatalogStore'
import request from '@/utils/request'

describe('live browser takeover', () => {
  const mock = new MockAdapter(request)
  let stop: () => void
  const draft = ref('')
  beforeEach(() => {
    vi.useFakeTimers()
    const pinia = createPinia()
    setActivePinia(pinia)
    ready.value = true
    snackbarState.show = false
    draft.value = ''
    const chat = useChatStore()
    const wrapper = mount({
      setup() {
        useBrowserSync(() => ({
          preferences: {
            textDraft: draft.value,
            theme: 'light',
            locale: 'en',
            audioVolume: 1,
            pausedModelId: null,
            pausedTriggerPercent: null,
            imageMode: false,
            imageToImage: false,
            imageDraft: '',
            negativePrompt: '',
          },
          pending: null,
          selectedModelId: null,
          messages: chat.messages,
          summaries: [],
          summaryPause: null,
          modelSettings: useModelCatalogStore().modelSettings,
          draftReferences: [],
        }))
        return () => null
      },
    })
    stop = () => {
      wrapper.unmount()
      disposePinia(pinia)
    }
  })

  afterEach(() => {
    stop()
    ready.value = false
    mock.reset()
    vi.useRealTimers()
  })

  async function edit(text: string) {
    draft.value = text
    await nextTick()
    await vi.advanceTimersByTimeAsync(500)
    await flushPromises()
  }

  it('retries a 413 without transcript media and keeps local originals and future edits', async () => {
    mock
      .onPut('session/browser')
      .replyOnce(413)
      .onPut('session/browser')
      .reply(200)
    const chat = useChatStore()
    chat.messages = [
      { id: 1, role: 'assistant', content: 'Hello', audio: ['audio'] },
      {
        id: 2,
        role: 'assistant',
        content: 'Image',
        imagePng: 'png',
        imageReferences: ['ref'],
        imageDetails: { prompt: 'Lake' },
      },
    ]
    await edit('draft')
    expect(mock.history.put).toHaveLength(2)
    const snapshot = JSON.parse(mock.history.put[1].data)
    expect(snapshot.messages).toEqual([
      { id: 1, role: 'assistant', content: 'Hello' },
      {
        id: 2,
        role: 'assistant',
        content: 'Image',
        imageDetails: { prompt: 'Lake' },
      },
    ])
    expect(snackbarState.message).not.toContain('Unknown')
    expect(chat.messages[0].audio).toEqual(['audio'])
    expect(chat.messages[1].imagePng).toBe('png')
    await edit('next')
    expect(JSON.parse(mock.history.put[2].data)).not.toHaveProperty('messages')
    chat.messages[0].content = 'Changed'
    await edit('latest')
    expect(JSON.parse(mock.history.put[3].data).messages[0]).toEqual({
      id: 1,
      role: 'assistant',
      content: 'Changed',
    })
    expect(ready.value).toBe(true)
  })

  it('resumes full media transfers when the oversized transcript is cleared', async () => {
    mock.onPut().replyOnce(413).onPut().reply(200)
    const chat = useChatStore()
    chat.messages = [
      { id: 1, role: 'assistant', content: 'One', audio: ['large'] },
    ]
    await edit('compact')
    chat.messages = []
    await edit('reset')
    chat.messages = [
      { id: 2, role: 'assistant', content: 'New', audio: ['small'] },
    ]
    await edit('fresh')
    expect(JSON.parse(mock.history.put.at(-1)!.data).messages[0].audio).toEqual(
      ['small'],
    )
  })

  it('resends the latest dirty snapshot on reconnect even if the chat has not changed', async () => {
    mock.onPut().networkErrorOnce().onPut().reply(200)
    await edit('unsynced')
    window.dispatchEvent(new Event('online'))
    await flushPromises()
    expect(mock.history.put).toHaveLength(2)
    expect(JSON.parse(mock.history.put[1].data).preferences.textDraft).toBe(
      'unsynced',
    )
    expect(ready.value).toBe(true)
    expect(snackbarState.show).toBe(false)
  })

  it('avoids uploading a transcript over the application limit', async () => {
    mock.onPut().reply(200)
    const audio = 'a'.repeat(32 * 1024 * 1024)
    const chat = useChatStore()
    chat.messages = [
      { id: 1, role: 'assistant', content: 'Text', audio: [audio] },
    ]
    await edit('large')
    expect(mock.history.put).toHaveLength(1)
    expect(JSON.parse(mock.history.put[0].data).messages).toEqual([
      { id: 1, role: 'assistant', content: 'Text' },
    ])
    expect(chat.messages[0].audio?.[0].length).toBe(audio.length)
    expect(snackbarState.message).toContain('Use Save then Load State')
  })

  it('recovers after a timeout and keeps only the latest edits', async () => {
    mock.onPut().timeoutOnce().onPut().reply(200)
    await edit('offline')
    draft.value = 'changed again'
    await nextTick()
    draft.value = 'latest'
    await nextTick()
    await vi.advanceTimersByTimeAsync(5000)
    expect(mock.history.put).toHaveLength(2)
    expect(JSON.parse(mock.history.put[1].data).preferences.textDraft).toBe(
      'latest',
    )
    expect(snackbarState.show).toBe(false)
  })

  it('coalesces edits while an upload is pending and resends changed messages', async () => {
    let release!: (response: [number]) => void
    const pending = new Promise<[number]>((resolve) => {
      release = resolve
    })
    mock
      .onPut()
      .replyOnce(() => pending)
      .onPut()
      .reply(200)
    const chat = useChatStore()
    chat.messages = [{ id: 1, role: 'user', content: 'first' }]
    await edit('initial')
    chat.messages[0].content = 'second'
    await edit('one')
    await edit('two')
    expect(mock.history.put).toHaveLength(1)
    release([200])
    await flushPromises()
    expect(mock.history.put).toHaveLength(2)
    expect(JSON.parse(mock.history.put[1].data)).toMatchObject({
      messages: [{ id: 1, content: 'second' }],
      preferences: { textDraft: 'two' },
    })
  })

  it('does not retry failed uploads after leaving the session', async () => {
    mock.onPut().networkError()
    await edit('draft')
    ready.value = false
    window.dispatchEvent(new Event('online'))
    await vi.advanceTimersByTimeAsync(60000)
    expect(mock.history.put).toHaveLength(1)
  })
})

import { flushPromises, mount } from '@vue/test-utils'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import ChatMessages from '@/components/chat/ChatMessages.vue'
import GoEmotionClassifier from '@/components/chat/GoEmotionClassifier.vue'
import type { ChatMessage } from '@/types'

class MockAudio {
  paused = true
  onplay: (() => void) | null = null
  onpause: (() => void) | null = null
  onended: (() => void) | null = null
  onerror: (() => void) | null = null
  play = vi.fn(async () => {
    this.paused = false
    this.onplay?.()
  })
  pause = vi.fn(() => {
    this.paused = true
    this.onpause?.()
  })

  constructor(readonly src: string) {}
}

describe('ChatMessages.vue', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('renders chat messages and typing indicator correctly', () => {
    const messages: ChatMessage[] = [
      { id: 1, role: 'user', content: 'Hi' },
      { id: 2, role: 'assistant', content: 'Hello' },
    ]

    const wrapper = mount(ChatMessages, {
      props: {
        typing: true,
        messages,
        editing: [],
      },
    })

    expect(wrapper.text()).toContain('Hi')
    expect(wrapper.text()).toContain('Hello')
    expect(wrapper.get('[role="status"]').text()).toContain(
      'Artificial intelligence is typing',
    )
    wrapper.unmount()
  })

  it('emits delete-message event when delete button is clicked in edit mode', async () => {
    const messages: ChatMessage[] = [{ id: 1, role: 'user', content: 'Hi' }]

    const wrapper = mount(ChatMessages, {
      props: {
        typing: false,
        messages,
        editing: [1],
      },
    })

    const deleteBtn = wrapper.find('.btn-chat')
    await deleteBtn.trigger('click')

    expect(wrapper.find('.v-list-item.deleting').exists()).toBe(true)
    expect(wrapper.emitted('delete-message')).toBeFalsy()

    await vi.advanceTimersByTimeAsync(350)

    expect(wrapper.emitted('delete-message')).toBeTruthy()
    expect(wrapper.emitted('delete-message')?.[0]).toEqual([1])
    wrapper.unmount()
  })

  it('saves the edited message by ID even when its position changes', async () => {
    const messages: ChatMessage[] = [
      { id: 1, role: 'user', content: 'First' },
      { id: 'reply', role: 'assistant', content: 'Second' },
    ]
    const wrapper = mount(ChatMessages, {
      props: { typing: false, messages, editing: [] },
    })

    const text = wrapper.get<HTMLElement>('.assistant .text-field')
    await text.trigger('click')
    expect(wrapper.emitted('edit-message')).toEqual([['reply']])
    await wrapper.setProps({ editing: ['reply'] })
    text.element.innerText = 'Edited reply'
    await wrapper.setProps({ messages: [messages[1], messages[0]] })
    await wrapper.get('.assistant .btn-chat.float-right').trigger('click')

    expect(wrapper.emitted('update-message-content')).toEqual([
      [{ id: 'reply', content: 'Edited reply' }],
    ])
    wrapper.unmount()
  })

  it('deletes only the message swiped to the right', async () => {
    const messages: ChatMessage[] = [
      { id: 1, role: 'user', content: 'First' },
      { id: 'reply', role: 'assistant', content: 'Second' },
    ]
    const wrapper = mount(ChatMessages, {
      props: { typing: false, messages, editing: [] },
    })
    const row = wrapper.get('.v-list-item.assistant')
    const touch = (clientX: number, clientY: number) => ({
      clientX,
      clientY,
      identifier: 5,
    })

    await row.trigger('touchstart', { touches: [touch(20, 30)] })
    await row.trigger('touchend', { changedTouches: [touch(230, 280)] })
    await row.trigger('touchstart', { touches: [touch(20, 30)] })
    await row.trigger('touchcancel')
    await row.trigger('touchend', { changedTouches: [touch(230, 40)] })
    expect(wrapper.find('.deleting').exists()).toBe(false)

    await row.trigger('touchstart', { touches: [touch(20, 30)] })
    await row.trigger('touchend', { changedTouches: [touch(230, 40)] })
    expect(row.classes()).toContain('deleting')
    expect(wrapper.find('.user.deleting').exists()).toBe(false)
    await vi.advanceTimersByTimeAsync(200)
    expect(wrapper.emitted('delete-message')).toEqual([['reply']])
    wrapper.unmount()
  })

  it('shows the GoEmotion panel only while an assistant message is edited', () => {
    const wrapper = mount(ChatMessages, {
      props: {
        typing: false,
        messages: [
          {
            id: 3,
            role: 'assistant',
            content: 'Hello',
            emotion: { joy: 82.3 },
          },
        ],
        editing: [],
      },
    })

    expect(wrapper.findComponent(GoEmotionClassifier).exists()).toBe(false)
    wrapper.unmount()

    const edited = mount(ChatMessages, {
      props: {
        typing: false,
        messages: [
          {
            id: 3,
            role: 'assistant',
            content: 'Hello',
            emotion: { joy: 82.3 },
          },
        ],
        editing: [3],
      },
    })
    expect(edited.findComponent(GoEmotionClassifier).exists()).toBe(true)
    edited.unmount()
  })

  it('moves the audio button between play and pause states', async () => {
    vi.stubGlobal(
      'Audio',
      class extends MockAudio {
        constructor(src: string) {
          super(src)
        }
      },
    )
    const wrapper = mount(ChatMessages, {
      props: {
        typing: false,
        messages: [
          {
            id: 4,
            role: 'assistant',
            content: 'Hello',
            audio: 'data:audio/wav;base64,AQI=',
          },
        ],
        editing: [],
      },
    })
    const audioButton = wrapper.find('button.audio-toggle')

    expect(audioButton.attributes('aria-label')).toBe('Play assistant audio')
    await expect(
      wrapper.vm.playMessageAudio(4, 'data:audio/wav;base64,AQI='),
    ).resolves.toBe(true)
    await flushPromises()
    expect(audioButton.attributes('aria-label')).toBe('Pause assistant audio')

    await audioButton.trigger('click')
    expect(audioButton.attributes('aria-label')).toBe('Play assistant audio')
    wrapper.unmount()
  })
})

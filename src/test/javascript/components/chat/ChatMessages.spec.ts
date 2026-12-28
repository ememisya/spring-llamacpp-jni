import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import ChatMessages from '@/components/chat/ChatMessages.vue'
import GoEmotionClassifier from '@/components/chat/GoEmotionClassifier.vue'
import * as chatApi from '@/api/chat'
import type { ChatMessage } from '@/types'
import { saveExpandedChatTurn } from '@/utils/chat-turn'
import { VSelect } from 'vuetify/components'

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
    saveExpandedChatTurn(null)
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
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

  it('polls only the active message when regenerating a streamed recording', async () => {
    const getPreview = vi.spyOn(chatApi, 'getTurnPreview').mockResolvedValue({
      text: '',
      complete: false,
      completedSpeechClips: [1],
    })
    const wrapper = mount(ChatMessages, {
      props: {
        messages: [
          { id: 1, role: 'user', content: 'First.' },
          { id: 2, role: 'assistant', content: 'One. Two.' },
        ],
        editing: [],
        typing: false,
        generatingAudioId: 2,
        audioPreview: {
          turnId: 'regen',
          progress: {
            stage: 'generatingSpeech',
            text: 'One. Two.',
            trackStreamClips: true,
            speechClips: [
              { sourceEnd: 4, complete: false },
              { sourceEnd: 9, complete: false },
            ],
          },
        },
      },
    })
    try {
      await flushPromises()
      expect(wrapper.findAll('.preview-text')).toHaveLength(1)
      expect(wrapper.get('.assistant .preview-text strong').text()).toBe('Two.')
      expect(getPreview).toHaveBeenCalledWith('regen', {
        signal: expect.any(AbortSignal),
      })
      await wrapper.setProps({ generatingAudioId: null, audioPreview: null })
      await vi.advanceTimersByTimeAsync(5000)
      expect(getPreview).toHaveBeenCalledTimes(1)
      expect(wrapper.find('.preview-text').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('updates the live preview only while the typing bubble is expanded', async () => {
    const getPreview = vi
      .spyOn(chatApi, 'getTurnPreview')
      .mockResolvedValueOnce({ text: 'First', complete: false })
      .mockResolvedValueOnce({ text: 'First chunk', complete: false })
      .mockResolvedValue({ text: 'First chunk, last chunk.', complete: true })
    const wrapper = mount(ChatMessages, {
      props: {
        typing: true,
        typingTurnId: 'current-turn',
        messages: [],
        editing: [],
      },
    })
    try {
      const bubble = wrapper.get('button.typing-toggle')
      expect(bubble.attributes('aria-expanded')).toBe('false')
      expect(getPreview).not.toHaveBeenCalled()

      await bubble.trigger('click')
      await flushPromises()
      expect(getPreview).toHaveBeenLastCalledWith('current-turn', {
        signal: expect.any(AbortSignal),
      })
      expect(bubble.attributes('aria-expanded')).toBe('true')
      expect(bubble.text()).toBe('First')
      await vi.advanceTimersByTimeAsync(1999)
      expect(getPreview).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(1)
      expect(bubble.text()).toBe('First chunk')

      await bubble.trigger('click')
      await vi.advanceTimersByTimeAsync(2000)
      expect(bubble.text()).toContain('Artificial intelligence is typing')
      expect(bubble.text()).not.toContain('First chunk')
      expect(getPreview).toHaveBeenCalledTimes(2)

      await bubble.trigger('click')
      await flushPromises()
      expect(bubble.text()).toBe('First chunk, last chunk.')
      await vi.advanceTimersByTimeAsync(2000)
      expect(getPreview).toHaveBeenCalledTimes(3)
      await wrapper.setProps({ typing: false })
      expect(wrapper.find('button').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('polls for completed stream clips after the text is ready', async () => {
    const text = 'First sentence. Second sentence. Third sentence.'
    const getPreview = vi
      .spyOn(chatApi, 'getTurnPreview')
      .mockResolvedValueOnce({
        text,
        complete: true,
        completedSpeechClips: [1],
      })
      .mockResolvedValue({ text, complete: true, completedSpeechClips: [0, 1] })
    const wrapper = mount(ChatMessages, {
      props: {
        typing: true,
        typingTurnId: 'stream-turn',
        typingProgress: {
          stage: 'generatingSpeech',
          text,
          trackStreamClips: true,
          speechClips: [16, 33, text.length].map((sourceEnd) => ({
            sourceEnd,
            complete: false,
          })),
        },
        messages: [],
        editing: [],
      },
    })
    try {
      expect(getPreview).not.toHaveBeenCalled()
      await wrapper.get('.typing-toggle').trigger('click')
      await flushPromises()
      const preview = wrapper.get('.preview-text')
      expect(preview.get('strong').text()).toBe('Second sentence.')
      await vi.advanceTimersByTimeAsync(2000)
      expect(preview.get('strong').text()).toBe(
        'First sentence. Second sentence.',
      )
      await wrapper.setProps({
        typingProgress: { stage: 'generatingSpeech', text },
      })
      expect(preview.find('strong').exists()).toBe(false)
      await vi.advanceTimersByTimeAsync(2000)
      expect(getPreview).toHaveBeenCalledTimes(2)
    } finally {
      wrapper.unmount()
    }
  })

  it('shows completed speech in bold and names the active feature only when expanded', async () => {
    const getPreview = vi.spyOn(chatApi, 'getTurnPreview')
    const text = '“First reply!” Second reply.'
    const firstEnd = '“First reply!” '.length
    const wrapper = mount(ChatMessages, {
      props: {
        typing: true,
        typingTurnId: 'current-turn',
        typingProgress: {
          stage: 'generatingSpeech',
          text,
          speechClips: [
            { sourceEnd: firstEnd, complete: false },
            { sourceEnd: text.length, complete: true },
          ],
        },
        messages: [],
        editing: [],
      },
    })
    try {
      const bubble = wrapper.get('button.typing-toggle')
      expect(bubble.text()).toBe('Artificial intelligence is typing...')
      expect(wrapper.find('.preview-text').exists()).toBe(false)

      await bubble.trigger('click')
      const preview = wrapper.get('.preview-text')
      expect(preview.classes()).not.toContain('animate-pulse')
      expect(preview.element.textContent).toBe(text)
      expect(preview.get('strong').text()).toBe('Second reply.')
      expect(bubble.get('[role="status"]').text()).toBe('Generating speech…')

      await wrapper.setProps({
        typingProgress: {
          stage: 'generatingSpeech',
          text,
          speechClips: [
            { sourceEnd: firstEnd, complete: false },
            { sourceEnd: text.length, complete: true, continuesSentence: true },
          ],
        },
      })
      expect(preview.find('strong').exists()).toBe(false)

      await wrapper.setProps({
        typingProgress: { stage: 'analyzingEmotion', text },
      })
      expect(preview.get('strong').text()).toBe(text)
      expect(preview.classes()).not.toContain('font-italic')

      await wrapper.setProps({
        typingProgress: { stage: 'encodingSpeech', text },
      })
      expect(preview.find('strong').exists()).toBe(false)
      expect(preview.classes()).toContain('font-italic')

      await wrapper.setProps({
        typingProgress: {
          stage: 'finishingReply',
          text,
          speechClips: [
            { sourceEnd: firstEnd, complete: true },
            { sourceEnd: text.length, complete: true },
          ],
        },
      })
      expect(preview.get('strong').text()).toBe(text)
      expect(bubble.get('[role="status"]').text()).toBe('Finishing the reply…')
      expect(getPreview).not.toHaveBeenCalled()

      await bubble.trigger('click')
      expect(bubble.text()).toBe('Artificial intelligence is typing...')
    } finally {
      wrapper.unmount()
    }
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

  it('commits a message on blur and closes its editor with Done', async () => {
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
    expect(wrapper.emitted('update-message-content')).toBeUndefined()
    await text.trigger('blur')
    expect(wrapper.emitted('update-message-content')).toEqual([
      [{ id: 'reply', content: 'Edited reply' }],
    ])
    expect(wrapper.emitted('finish-editing-message')).toBeUndefined()
    await wrapper.setProps({
      messages: [{ ...messages[1], content: 'Edited reply' }, messages[0]],
    })
    await wrapper.get('.assistant .btn-chat.float-right').trigger('click')
    expect(wrapper.emitted('finish-editing-message')).toEqual([['reply']])
    expect(wrapper.emitted('update-message-content')).toHaveLength(1)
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

  it('shows numerical scores for the hovered or held sentence only in read mode', async () => {
    const sentence = '🙂 Hello.'
    const prefix = `${sentence}\nNo scores here. `
    const content = prefix + sentence
    const wrapper = mount(ChatMessages, {
      attachTo: document.body,
      props: {
        typing: false,
        messages: [
          {
            id: 3,
            role: 'assistant',
            content,
            emotion: { neutral: 90 },
            sentenceEmotions: [
              { start: 0, end: sentence.length, scores: { joy: 82.3 } },
              {
                start: prefix.length,
                end: content.length,
                scores: { anger: 14.5 },
              },
            ],
          },
        ],
        editing: [],
      },
    })
    try {
      const text = wrapper.get('.assistant .text-field')
      expect(text.element.textContent).toBe(content)
      const [first, last] = text.findAll('.emotion-sentence')
      expect(first.classes()).toContain('animate-pulse-on-hover')
      const activeTooltip = () =>
        document.querySelector('[role="tooltip"].v-overlay--active')

      expect(activeTooltip()).toBeNull()
      await last.trigger('mouseenter')
      await vi.advanceTimersByTimeAsync(20)
      expect(activeTooltip()?.id).toBe(last.attributes('aria-describedby'))
      expect(activeTooltip()?.querySelector('.score')?.textContent).toBe(
        '14.5%',
      )
      expect(activeTooltip()?.querySelector('.track')).toBeNull()
      await last.trigger('mouseleave')
      await vi.advanceTimersByTimeAsync(20)
      expect(activeTooltip()).toBeNull()

      const touch = { clientX: 20, clientY: 30, identifier: 1 }
      await first.trigger('touchstart', { touches: [touch] })
      await first.trigger('touchmove', {
        touches: [{ ...touch, clientY: 60 }],
      })
      await vi.advanceTimersByTimeAsync(600)
      expect(activeTooltip()).toBeNull()
      await first.trigger('touchend', { changedTouches: [touch] })

      await first.trigger('touchstart', { touches: [touch] })
      await vi.advanceTimersByTimeAsync(499)
      expect(activeTooltip()).toBeNull()
      await vi.advanceTimersByTimeAsync(1)
      expect(activeTooltip()?.id).toBe(first.attributes('aria-describedby'))
      expect(activeTooltip()?.querySelector('.score')?.textContent).toBe(
        '82.3%',
      )
      const release = new Event('touchend', { bubbles: true, cancelable: true })
      first.element.dispatchEvent(release)
      expect(release.defaultPrevented).toBe(true)
      expect(activeTooltip()).not.toBeNull()
      await vi.advanceTimersByTimeAsync(1800)
      expect(activeTooltip()).toBeNull()
      expect(wrapper.emitted('edit-message')).toBeUndefined()

      await wrapper.setProps({ editing: [3] })
      expect(text.element.textContent).toBe(content)
      expect(text.find('.emotion-sentence').exists()).toBe(false)
      const card = wrapper.getComponent(GoEmotionClassifier)
      expect(card.find('.track').exists()).toBe(true)
      // Older replies can also carry an independent response classification.
      expect(card.props('emotion')).toEqual({ joy: 41.15, anger: 7.25 })
    } finally {
      wrapper.unmount()
    }
  })

  it('places audio creation below the summary action on user and assistant messages', async () => {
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
          { id: 3, role: 'user', content: 'Hi' },
          {
            id: 4,
            role: 'assistant',
            content: 'Hello',
            audio: ['data:audio/wav;base64,AQI='],
          },
        ],
        summaries: [{ id: 'summary', content: 'Greeting', messageIds: [3, 4] }],
        editing: [],
      },
    })
    const [audioButton, summaryButton, recreate] = wrapper
      .get('.assistant .bubble-actions')
      .findAll('button')
    expect(summaryButton.attributes('aria-label')).toBe(
      'Edit message group summary',
    )
    expect(
      wrapper
        .get('.user .bubble-actions')
        .findAll('button')
        .map((button) => button.attributes('aria-label')),
    ).toEqual(['Edit message group summary', 'Create audio'])
    expect(recreate.attributes('aria-label')).toBe('Recreate audio')
    await recreate.trigger('click')
    await wrapper.get('.user [aria-label="Create audio"]').trigger('click')
    expect(wrapper.emitted('generate-audio')).toEqual([
      [wrapper.props('messages')[1]],
      [wrapper.props('messages')[0]],
    ])

    expect(audioButton.attributes('aria-label')).toBe('Play assistant audio')
    await expect(
      wrapper.vm.playMessageAudio(4, ['data:audio/wav;base64,AQI=']),
    ).resolves.toBe(true)
    await flushPromises()
    expect(audioButton.attributes('aria-label')).toBe('Pause assistant audio')

    await audioButton.trigger('click')
    expect(audioButton.attributes('aria-label')).toBe('Play assistant audio')
    wrapper.unmount()
  })

  it('keeps create audio available without a summary and limits cancellation to the active bubble', async () => {
    const messages: ChatMessage[] = [
      { id: 0, role: 'user', content: 'Read this' },
      { id: 'answer', role: 'assistant', content: 'Or this' },
      { id: 'image', role: 'assistant', content: 'Image', imagePng: 'abc' },
    ]
    const wrapper = mount(ChatMessages, {
      props: { messages, typing: false, editing: [] },
    })
    try {
      expect(wrapper.findAll('[aria-label="Create audio"]')).toHaveLength(2)
      expect(wrapper.find('.image-bubble .bubble-actions').exists()).toBe(false)
      await wrapper.setProps({ generatingAudioId: 0, audioDisabled: true })
      expect(
        wrapper
          .get('.assistant [aria-label="Create audio"]')
          .attributes('disabled'),
      ).toBeDefined()
      await wrapper.get('[aria-label="Stop audio generation"]').trigger('click')
      expect(wrapper.emitted('generate-audio')).toEqual([[messages[0]]])
    } finally {
      wrapper.unmount()
    }
  })

  it('offers association and disassociation from the message popover', async () => {
    const message: ChatMessage = { id: 5, role: 'user', content: 'Original' }
    const summary = { id: 'first', content: 'First summary', messageIds: [5] }
    const second = { id: 'second', content: 'Second summary', messageIds: [] }
    const wrapper = mount(ChatMessages, {
      props: {
        typing: false,
        messages: [message],
        summaries: [summary, second],
        editing: [],
      },
      global: { plugins: [createPinia()], stubs: { Teleport: true } },
    })
    try {
      const button = (label: string) =>
        wrapper
          .get('[role="dialog"]')
          .findAll('button')
          .find((item) => item.text() === label)!
      await wrapper
        .get('[aria-label="Edit message group summary"]')
        .trigger('click')
      await button('Remove from summary').trigger('click')
      expect(wrapper.emitted('set-message-summary')).toEqual([[message, null]])

      await wrapper.setProps({
        summaries: [{ ...summary, messageIds: [] }, second],
      })
      await wrapper
        .get('[aria-label="Associate with summary"]')
        .trigger('click')
      const picker = wrapper.getComponent(VSelect)
      await picker.vm.$emit('update:modelValue', second.id)
      expect(picker.props('modelValue')).toBe(second.id)
      const associate = button('Associate with summary')
      expect(associate.attributes('disabled')).toBeUndefined()
      await associate.trigger('click')
      expect(wrapper.emitted('set-message-summary')).toEqual([
        [message, null],
        [message, second.id],
      ])
    } finally {
      wrapper.unmount()
    }
  })
})

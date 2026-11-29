import { mount, flushPromises } from '@vue/test-utils'
import {
  describe,
  it,
  expect,
  vi,
  beforeEach,
  afterEach,
  type MockInstance,
} from 'vitest'

import { VAppBarNavIcon, VLayout } from 'vuetify/components'
import HomeView from '@/views/HomeView.vue'
import TopBar from '@/components/layout/TopBar.vue'
import SideDrawer from '@/components/layout/SideDrawer.vue'
import ChatInput from '@/components/chat/ChatInput.vue'
import ChatSettings from '@/components/chat/settings/ChatSettings.vue'

import * as T from '@/store/chat.types'
import * as chatApi from '@/api/chat'
import { store, key } from '@/store'
import request from '@/utils/request'
import { snackbarState } from '@/composables/useSnackbar'
import MockAdapter from 'axios-mock-adapter'

const mockAxios = new MockAdapter(request)

describe('HomeView.vue', () => {
  let dispatchSpy: MockInstance

  beforeEach(() => {
    mockAxios.reset()
    snackbarState.message = ''
    snackbarState.show = false
    mockAxios.onPost('/chat/completions').reply(200, 'Mocked response')
    mockAxios.onPost('/chat/encoder').reply(200, 'Classification Result')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios.onPost('/chat/reload-model').reply(200)
    mockAxios.onGet('/chat/models-list').reply(200, ['Stheno', '5'])
    mockAxios.onGet('/chat/model-slot').reply(200, 0)
    mockAxios.onGet('/chat/application-config').reply(200, {
      featureSlots: {},
    })
    mockAxios.onGet(/\/chat\/.*log.*/).reply(200, [])

    vi.clearAllMocks()

    // Spies on API calls while calling the original code
    vi.spyOn(chatApi, 'postCompletions')
    vi.spyOn(chatApi, 'postEncoder')
    vi.spyOn(chatApi, 'postClassifier')
    vi.spyOn(chatApi, 'postTts')
    vi.spyOn(chatApi, 'getModelSlot')

    dispatchSpy = vi.spyOn(store, 'dispatch')

    store.state.chatList = [
      { id: 1, role: 'assistant', content: 'Hello World' },
    ]
    store.state.requestPending = false
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  const mountHomeView = (
    attachTo?: HTMLElement,
    stubs: Record<string, boolean> = {},
  ) => {
    return mount(VLayout, {
      attachTo,
      slots: {
        default: HomeView,
      },
      global: {
        plugins: [[store, key]],
        stubs: {
          ChatParamsSelect: true,
          TransitionGroup: false,
          ...stubs,
        },
      },
    })
  }

  it('renders the view successfully', () => {
    const wrapper = mountHomeView()
    expect(wrapper.findComponent(HomeView).exists()).toBe(true)
  })

  it('closes the drawer when its scrim is clicked', async () => {
    const wrapper = mountHomeView()
    const drawer = wrapper.findComponent(SideDrawer)

    await wrapper.findComponent(VAppBarNavIcon).trigger('click')
    expect(drawer.props('drawer')).toBe(true)

    await wrapper.get('.v-navigation-drawer__scrim').trigger('click')
    expect(drawer.props('drawer')).toBe(false)
  })

  it('closes the drawer on a page click outside the scrim and drawer', async () => {
    // Keep textarea autosizing out of the attached Happy DOM test.
    const wrapper = mountHomeView(document.body, { ChatSettings: true })
    try {
      const drawer = wrapper.getComponent(SideDrawer)
      const toggle = wrapper.getComponent(VAppBarNavIcon)
      await toggle.trigger('click')
      expect(drawer.props('drawer')).toBe(true)

      const drawerContent = wrapper.get('.side-drawer .v-sheet')
      await drawerContent.trigger('mousedown')
      await drawerContent.trigger('click')
      expect(drawer.props('drawer')).toBe(true)

      const chat = wrapper.get('#chat-messages')
      await chat.trigger('mousedown')
      await chat.trigger('click')
      await vi.waitFor(() => expect(drawer.props('drawer')).toBe(false))
    } finally {
      wrapper.unmount()
    }
  })

  it('removes messages immediately when TopBar emits clear-chat', async () => {
    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    const topBar = homeView.findComponent(TopBar)
    expect(homeView.get('#chat-messages').findAll('.v-list-item')).toHaveLength(
      1,
    )

    await topBar.vm.$emit('clear-chat')

    expect(dispatchSpy).toHaveBeenCalledWith(T.CLEAR_CHAT_ACTION)
    expect(homeView.get('#chat-messages').findAll('.v-list-item')).toHaveLength(
      0,
    )
  })

  it('triggers send message flow when ChatInput emits send-message', async () => {
    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    const chatInput = homeView.findComponent(ChatInput)

    await flushPromises()
    await chatInput.vm.$emit('send-message', 'Hello AI')
    await flushPromises()

    expect(dispatchSpy).toHaveBeenCalledWith(T.ADD_MESSAGE_ACTION, {
      role: 'user',
      id: expect.any(Number),
      content: 'Hello AI',
    })
    expect(chatApi.postCompletions).toHaveBeenCalled()
  })

  it('updates chat settings from component events', async () => {
    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    const chatSettings = homeView.findComponent(ChatSettings)

    await chatSettings.vm.$emit('update-system-message', 'New System Message')

    expect(dispatchSpy).toHaveBeenCalledWith(
      T.SET_SYSTEM_MESSAGE_ACTION,
      'New System Message',
    )
  })

  it('skips encoder and TTS when no TTS model slot is configured', async () => {
    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView
      .findComponent(ChatInput)
      .vm.$emit('send-message', 'A plain text response')
    await flushPromises()

    expect(chatApi.postCompletions).toHaveBeenCalled()
    expect(chatApi.postEncoder).not.toHaveBeenCalled()
    expect(chatApi.postTts).not.toHaveBeenCalled()
  })

  it('sends Chat Settings values with TTS requests', async () => {
    mockAxios.onGet('/chat/application-config').reply(200, {
      featureSlots: { ttsModelSlot: 1 },
      ttsSettings: {
        contextLength: 2048,
        batchSize: 256,
        uBatchSize: 64,
        temperature: 1.0,
        topK: 50,
        maxTokens: 0,
        minP: 0.125,
        rngSeed: 42,
      },
    })
    mockAxios.onPost('/chat/tts').reply(200, 'AQI=')

    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView
      .findComponent(ChatInput)
      .vm.$emit('send-message', 'A plain text response')
    await flushPromises()

    const completionRequest = chatApi.postCompletions.mock.calls[0][0]
    const ttsRequest = chatApi.postTts.mock.calls[0][0]
    expect(completionRequest.temperature).toBe(store.getters.temperature)
    expect(completionRequest.topK).toBe(store.getters.topK)
    expect(completionRequest.contextSize).toBe(store.getters.contextSize)
    expect(completionRequest.batchSize).toBe(store.getters.batchSize)
    expect(completionRequest.uBatchSize).toBe(store.getters.uBatchSize)
    expect(ttsRequest.contextSize).toBe(store.getters.contextSize)
    expect(ttsRequest.batchSize).toBe(store.getters.batchSize)
    expect(ttsRequest.uBatchSize).toBe(store.getters.uBatchSize)
    expect(ttsRequest.maxTokens).toBe(store.getters.maxTokens)
    expect(ttsRequest.minP).toBe(store.getters.minP)
    expect(ttsRequest.rngSeed).toBe(store.getters.rngSeed)
    expect(completionRequest.maxTokens).toBe(store.getters.maxTokens)
    expect(completionRequest.minP).toBe(store.getters.minP)
    expect(completionRequest.rngSeed).toBe(store.getters.rngSeed)
    expect(ttsRequest.temperature).toBe(store.getters.temperature)
    expect(ttsRequest.topK).toBe(store.getters.topK)
  })

  it('uses BERT embeddings for emotion classification and T5 embeddings for TTS', async () => {
    mockAxios.resetHandlers()
    mockAxios.onPost('/chat/completions').reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios.onPost('/chat/reload-model').reply(200)
    mockAxios.onGet('/chat/models-list').reply(200, ['Stheno', '5'])
    mockAxios.onGet('/chat/model-slot').reply(200, 0)
    mockAxios.onGet('/chat/chat-params-log-identifiers').reply(200, [])
    mockAxios.onGet('/chat/application-config').reply(200, {
      featureSlots: { bertEncoderSlot: 0, t5EncoderSlot: 1, ttsModelSlot: 1 },
    })
    mockAxios.onPost('/chat/encoder').replyOnce(
      200,
      JSON.stringify({
        result: {
          n_tokens: 1,
          n_embd: 2,
          embeddings: [[0.25, 0.75]],
        },
      }),
    )
    mockAxios.onPost('/chat/encoder').replyOnce(
      200,
      JSON.stringify({
        result: 'unused decoder output',
        n_tokens: 1,
        n_embd: 2,
        embeddings: [[0.5, 0.5]],
      }),
    )
    const classifier = Object.fromEntries(
      [
        'admiration',
        'amusement',
        'anger',
        'annoyance',
        'approval',
        'caring',
        'confusion',
        'curiosity',
        'desire',
        'disappointment',
        'disapproval',
        'disgust',
        'embarrassment',
        'excitement',
        'fear',
        'gratitude',
        'grief',
        'joy',
        'love',
        'nervousness',
        'optimism',
        'pride',
        'realization',
        'relief',
        'remorse',
        'sadness',
        'surprise',
        'neutral',
      ].map((label) => [label, label === 'joy' ? 1 : 0]),
    )
    mockAxios.onPost('/chat/classifier').reply(200, JSON.stringify(classifier))
    mockAxios.onPost('/chat/tts').reply(200, 'AQI=')

    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView.findComponent(ChatInput).vm.$emit('send-message', 'Hello AI')
    await flushPromises()
    expect(chatApi.postEncoder).toHaveBeenCalledTimes(2)
    expect(chatApi.postEncoder.mock.calls[0][1]).toEqual({
      applyTemplate: false,
      withEmbeddings: true,
    })
    expect(chatApi.postEncoder.mock.calls[1][1]).toEqual({
      applyTemplate: false,
      withEmbeddings: true,
    })
    expect(chatApi.postEncoder.mock.calls[1][0].messages[0].content).toContain(
      'happy tone',
    )
    expect(chatApi.postClassifier).toHaveBeenCalledWith(
      { embeddings: [[0.25, 0.75]] },
      'bert-go-emotion',
    )
    expect(chatApi.postTts).toHaveBeenCalled()
    const ttsRequest = chatApi.postTts.mock.calls[0][0]
    expect(ttsRequest.embeddings).toEqual([[0.5, 0.5]])
    expect(ttsRequest.maxTokens).toBe(store.getters.maxTokens)
    expect(ttsRequest.batchSize).toBe(store.getters.batchSize)
    expect(ttsRequest.uBatchSize).toBe(store.getters.uBatchSize)
    const encoderRequests = mockAxios.history.post.filter(
      (request) => request.url === '/chat/encoder',
    )
    expect(encoderRequests).toHaveLength(2)
    expect(encoderRequests[0].params).toEqual({
      applyTemplate: false,
      withEmbeddings: true,
    })
    const classifierRequest = mockAxios.history.post.find(
      (request) => request.url === '/chat/classifier',
    )
    expect(classifierRequest?.params).toEqual({ type: 'bert-go-emotion' })
    expect(JSON.parse(classifierRequest?.data ?? '{}')).toEqual({
      embeddings: [[0.25, 0.75]],
    })
  })

  it('continues to T5 and TTS when the BERT encoder returns a 400', async () => {
    mockAxios.resetHandlers()
    mockAxios.onPost('/chat/completions').reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios.onPost('/chat/reload-model').reply(200)
    mockAxios
      .onPost('/chat/encoder')
      .replyOnce(
        400,
        JSON.stringify({ message: 'GoEmotion metadata was not found' }),
      )
    mockAxios.onPost('/chat/encoder').replyOnce(
      200,
      JSON.stringify({
        result: 'unused decoder output',
        n_tokens: 1,
        n_embd: 2,
        embeddings: [[0.5, 0.5]],
      }),
    )
    mockAxios.onPost('/chat/tts').reply(200, 'AQI=')
    mockAxios.onGet('/chat/models-list').reply(200, ['Stheno', '5'])
    mockAxios.onGet('/chat/model-slot').reply(200, 0)
    mockAxios.onGet('/chat/chat-params-log-identifiers').reply(200, [])
    mockAxios.onGet('/chat/application-config').reply(200, {
      featureSlots: { bertEncoderSlot: 0, t5EncoderSlot: 1, ttsModelSlot: 1 },
    })

    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView.findComponent(ChatInput).vm.$emit('send-message', 'Hello AI')
    await flushPromises()
    await vi.waitFor(() => {
      expect(dispatchSpy).toHaveBeenCalledWith(
        T.ADD_MESSAGE_ACTION,
        expect.objectContaining({
          role: 'assistant',
          content: 'Mocked response',
        }),
      )
      expect(snackbarState.message).toContain(
        'GoEmotion metadata was not found',
      )
    })

    expect(chatApi.postEncoder).toHaveBeenCalledTimes(2)
    expect(chatApi.postClassifier).not.toHaveBeenCalled()
    expect(chatApi.postTts).toHaveBeenCalled()
    expect(chatApi.postTts.mock.calls[0][0].embeddings).toEqual([[0.5, 0.5]])
    expect(snackbarState.color).toBe('warning')
  })

  it('fetches model slot successfully', async () => {
    mountHomeView()
    await flushPromises()

    expect(chatApi.getModelSlot).toHaveBeenCalled()
  })
})

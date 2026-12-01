import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import {
  describe,
  it,
  expect,
  vi,
  beforeEach,
  afterEach,
  type MockInstance,
} from 'vitest'

import { VAppBarNavIcon, VBtn, VLayout } from 'vuetify/components'
import HomeView from '@/views/HomeView.vue'
import ApplicationSettings from '@/components/layout/ApplicationSettings.vue'
import SideDrawer from '@/components/layout/SideDrawer.vue'
import ChatInput from '@/components/chat/ChatInput.vue'
import ChatStateSelect from '@/components/chat/ChatStateSelect.vue'
import ChatLoadModel from '@/components/chat/settings/ChatLoadModel.vue'
import ChatFlowDialog from '@/components/chat/settings/ChatFlowDialog.vue'
import FeatureSlotsDialog from '@/components/chat/settings/FeatureSlotsDialog.vue'
import ChatSettings from '@/components/chat/settings/ChatSettings.vue'

import * as T from '@/store/chat.types'
import * as chatApi from '@/api/chat'
import * as modelApi from '@/api/model-entry'
import type {
  ChatFlowRule,
  ChatTextSettings,
  ModelEntry,
  FeatureSlots,
} from '@/types'
import { store, key } from '@/store'
import request from '@/utils/request'
import { snackbarState } from '@/composables/useSnackbar'
import MockAdapter from 'axios-mock-adapter'

const mockAxios = new MockAdapter(request)

const chatModel: ModelEntry = {
  id: 10,
  label: 'Stheno',
  path: '/models/chat.gguf',
  gpuLayers: 0,
  purpose: 'CHAT',
}
const bertModel: ModelEntry = {
  id: 20,
  label: 'BERT',
  path: '/models/bert.gguf',
  gpuLayers: 0,
  purpose: 'BERT_ENCODER',
}
const t5Model: ModelEntry = {
  id: 40,
  label: 'T5',
  path: '/models/t5.gguf',
  gpuLayers: 0,
  purpose: 'T5_ENCODER',
}
const ttsModel: ModelEntry = {
  id: 90,
  label: 'Parler',
  path: '/models/tts.gguf',
  gpuLayers: 0,
  purpose: 'TTS',
}

const alternateTtsModel: ModelEntry = {
  ...ttsModel,
  id: 120,
  label: 'Alternate Parler',
  path: '/models/alternate-tts.gguf',
}
const disabledSpeech: FeatureSlots = {
  bertModelId: null,
  t5ModelId: null,
  ttsModelId: null,
}
const fullFeatureSlots: FeatureSlots = {
  bertModelId: bertModel.id,
  t5ModelId: t5Model.id,
  ttsModelId: ttsModel.id,
}

describe('HomeView.vue', () => {
  let dispatchSpy: MockInstance
  let settings: Record<string, unknown>
  let mountedView: VueWrapper | undefined

  beforeEach(() => {
    mockAxios.reset()
    settings = { ...store.getters.chatSettings }
    store.state.selectedModelId = null
    store.state.chatStateSettings = null
    snackbarState.message = ''
    snackbarState.show = false
    mockAxios.onPost('/chat/completions').reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios.onGet('/model-entries').reply(200, [chatModel])
    mockAxios.onGet('/model-entries/feature-slots').reply(200, disabledSpeech)
    mockAxios.onGet('/chat-flow').reply(200, [])
    mockAxios
      .onGet('/model-entries/selection')
      .reply(200, { modelEntryId: chatModel.id })
    mockAxios.onGet('/model-entries/10/chat-params').reply(200, settings)
    for (const model of [bertModel, t5Model, ttsModel, alternateTtsModel]) {
      mockAxios
        .onGet(`/model-entries/${model.id}/chat-params`)
        .reply(200, settings)
    }
    mockAxios.onGet('/chat-states/identifiers').reply(200, [])

    vi.clearAllMocks()

    // Spies on API calls while calling the original code
    vi.spyOn(chatApi, 'postCompletions')
    vi.spyOn(chatApi, 'postEncoder')
    vi.spyOn(chatApi, 'postClassifier')
    vi.spyOn(chatApi, 'postTts')
    vi.spyOn(modelApi, 'getSelection')

    dispatchSpy = vi.spyOn(store, 'dispatch')

    store.state.chatList = [
      { id: 1, role: 'assistant', content: 'Hello World' },
    ]
    store.state.requestPending = false
  })

  afterEach(() => {
    if (mountedView?.exists()) mountedView.unmount()
    mountedView = undefined
    vi.restoreAllMocks()
  })

  const mountHomeView = (
    attachTo?: HTMLElement,
    stubs: Record<string, boolean> = {},
  ) => {
    const wrapper = mount(VLayout, {
      attachTo,
      slots: {
        default: HomeView,
      },
      global: {
        plugins: [[store, key]],
        stubs: {
          ChatStateSelect: true,
          TransitionGroup: false,
          ...stubs,
        },
      },
    })
    mountedView = wrapper
    return wrapper
  }

  async function openSavedStatePicker(wrapper: VueWrapper) {
    const toolbar = wrapper.getComponent(ApplicationSettings)
    const actions = toolbar
      .findAllComponents(VBtn)
      .find((button) => button.props('icon') === 'mdi-menu-open')!
    await actions.trigger('click')
    const savedStates = toolbar
      .findAllComponents(VBtn)
      .find((button) => button.props('icon') === 'mdi-sync')!
    await savedStates.trigger('click')
    return wrapper.getComponent(ChatStateSelect)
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

  it('removes messages immediately when ApplicationSettings emits clear-chat', async () => {
    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    const toolbar = homeView.getComponent(ApplicationSettings)
    await flushPromises()
    expect(homeView.get('#chat-messages').findAll('.v-list-item')).toHaveLength(
      1,
    )

    await toolbar.vm.$emit('clear-chat')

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

  it('loads the chat model before posting when the selection points to Parler', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onPost('/model-entries/10/load').reply(204)
    const wrapper = mountHomeView()
    try {
      await flushPromises()
      store.commit(T.SET_SELECTED_MODEL, ttsModel.id)
      const input = wrapper.getComponent(ChatInput)
      await input.get('input').setValue('Send this to chat')
      await input.get('input').trigger('keydown', { key: 'Enter' })
      await flushPromises()

      const posts = mockAxios.history.post.filter(
        ({ url }) => url?.endsWith('/load') || url === '/chat/completions',
      )
      expect(posts.map(({ url }) => url)).toEqual([
        '/model-entries/10/load',
        '/chat/completions',
      ])
      expect(JSON.parse(posts[1].data).modelEntryId).toBe(chatModel.id)
      expect(store.state.selectedModelId).toBe(chatModel.id)
    } finally {
      wrapper.unmount()
    }
  })

  it('keeps the message in the conversation if the chat model cannot load', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios
      .onPost('/model-entries/10/load')
      .reply(400, { message: 'Chat model is unavailable' })
    const wrapper = mountHomeView()
    try {
      await flushPromises()
      store.commit(T.SET_SELECTED_MODEL, ttsModel.id)
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Keep this message')
      await flushPromises()

      expect(chatApi.postCompletions).not.toHaveBeenCalled()
      expect(store.state.chatList.at(-1)?.content).toBe('Keep this message')
      expect(snackbarState.message).toBe('Chat model is unavailable')
    } finally {
      wrapper.unmount()
    }
  })

  it('saves the system message and scratchpad on change without a confirmation snackbar', async () => {
    const defaultsUrl = '/model-entries/10/chat-params'
    mockAxios.onPut(defaultsUrl).reply(200, settings)
    const wrapper = mountHomeView()
    try {
      await flushPromises()
      const controls = wrapper.getComponent(ChatSettings)
      const fields = controls.findAll('textarea:not([readonly])')
      expect(fields).toHaveLength(2)
      const [prompt, scratchPad] = fields

      prompt.element.value = 'Use this system prompt'
      await prompt.trigger('input')
      expect(mockAxios.history.put).toHaveLength(0)
      await prompt.trigger('change')
      await flushPromises()
      expect(mockAxios.history.put).toHaveLength(1)
      expect(JSON.parse(mockAxios.history.put[0].data)).toMatchObject({
        systemMessage: 'Use this system prompt',
      })

      scratchPad.element.value = 'Notes for this model'
      await scratchPad.trigger('input')
      expect(mockAxios.history.put).toHaveLength(1)
      await scratchPad.trigger('change')
      await flushPromises()
      expect(mockAxios.history.put).toHaveLength(2)
      expect(JSON.parse(mockAxios.history.put[1].data)).toMatchObject({
        scratchPad: 'Notes for this model',
      })

      expect(snackbarState.show).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('keeps queued edits with their model and waits for them before loading it again', async () => {
    const otherModel: ModelEntry = {
      ...chatModel,
      id: 31,
      label: 'Other chat model',
    }
    const defaultsUrl = '/model-entries/10/chat-params'
    let savedSettings = {
      ...settings,
      temperature: 0.8,
      systemMessage: 'First prompt',
      scratchPad: 'First notes',
    }
    let releaseFirstSave!: () => void
    const firstSave = new Promise<void>((resolve) => {
      releaseFirstSave = resolve
    })
    mockAxios.onGet('/model-entries').reply(200, [chatModel, otherModel])
    mockAxios.onGet(defaultsUrl).reply(() => [200, savedSettings])
    mockAxios.onGet('/model-entries/31/chat-params').reply(200, {
      ...settings,
      temperature: 0.75,
      systemMessage: 'Other prompt',
      scratchPad: 'Other notes',
    })
    mockAxios.onPost('/model-entries/31/load').reply(204)
    mockAxios.onPost('/model-entries/10/load').reply(204)
    mockAxios.onPut(defaultsUrl).replyOnce(async (request) => {
      await firstSave
      savedSettings = JSON.parse(request.data)
      return [200, savedSettings]
    })
    mockAxios.onPut(defaultsUrl).reply((request) => {
      savedSettings = JSON.parse(request.data)
      return [200, savedSettings]
    })

    const wrapper = mountHomeView()
    try {
      await flushPromises()
      const controls = wrapper.getComponent(ChatSettings)
      const picker = wrapper.getComponent(ChatLoadModel)
      const updateText = (changes: Partial<ChatTextSettings>) =>
        controls.setValue(
          { ...controls.props('settings'), ...changes },
          'settings',
        )
      const saveModelParams = picker.props('saveModelParams')!
      void saveModelParams(chatModel.id, {
        ...store.getters.chatSettings,
        temperature: 0.6,
      })
      await flushPromises()
      void saveModelParams(chatModel.id, {
        ...store.getters.chatSettings,
        temperature: 0.5,
        maxTokens: 321,
      })
      await updateText({ systemMessage: 'New first prompt' })
      await updateText({ scratchPad: 'New first notes' })
      expect(mockAxios.history.put).toHaveLength(1)

      await picker.vm.$emit('model-selected', otherModel.id)
      await flushPromises()
      expect(store.state.selectedModelId).toBe(otherModel.id)
      expect(store.state.temperature).toBe(0.75)
      expect(store.state.systemMessage).toBe('Other prompt')
      expect(store.state.scratchPad).toBe('Other notes')
      expect(mockAxios.history.put).toHaveLength(1)

      await picker.vm.$emit('model-selected', chatModel.id)
      await flushPromises()
      expect(store.state.selectedModelId).toBe(otherModel.id)
      expect(
        mockAxios.history.get.filter(({ url }) => url === defaultsUrl),
      ).toHaveLength(1)

      releaseFirstSave()
      await vi.waitFor(() =>
        expect(store.state.selectedModelId).toBe(chatModel.id),
      )
      expect(mockAxios.history.put.map(({ url }) => url)).toEqual([
        defaultsUrl,
        defaultsUrl,
      ])
      expect(savedSettings).toMatchObject({
        temperature: 0.5,
        maxTokens: 321,
        systemMessage: 'New first prompt',
        scratchPad: 'New first notes',
      })
      expect(store.state.systemMessage).toBe('New first prompt')
      expect(store.state.scratchPad).toBe('New first notes')
      expect(store.state.temperature).toBe(0.5)
      expect(store.state.maxTokens).toBe(321)
    } finally {
      releaseFirstSave()
      wrapper.unmount()
    }
  })

  it('skips speech when Parler is turned off in the flow', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/model-entries/feature-slots').reply(200, {
      ...fullFeatureSlots,
      ttsModelId: null,
    })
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

  it('uses the profile of the Parler model selected in Feature Slots', async () => {
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, ttsModel, alternateTtsModel])
    mockAxios.onGet('/model-entries/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: alternateTtsModel.id,
    })
    const speechParams = {
      contextSize: 2048,
      batchSize: 256,
      uBatchSize: 64,
      temperature: 1.0,
      topK: 50,
      maxTokens: 0,
      minP: 0.125,
      rngSeed: 42,
    }
    mockAxios
      .onGet(`/model-entries/${alternateTtsModel.id}/chat-params`)
      .reply(200, { ...settings, ...speechParams })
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
    expect(ttsRequest).toMatchObject({
      ...speechParams,
      modelEntryId: alternateTtsModel.id,
    })
    expect(completionRequest).toMatchObject({
      modelEntryId: chatModel.id,
      contextSize: store.getters.contextSize,
      temperature: store.getters.temperature,
      maxTokens: store.getters.maxTokens,
    })
    expect(
      mockAxios.history.get.some(
        ({ url }) => url === `/model-entries/${ttsModel.id}/chat-params`,
      ),
    ).toBe(false)
  })

  it('uses BERT embeddings for emotion classification and T5 embeddings for TTS', async () => {
    mockAxios.onPost('/chat/completions').reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, bertModel, t5Model, ttsModel])
    mockAxios.onGet('/model-entries/feature-slots').reply(200, fullFeatureSlots)
    const bertParams = { contextSize: 512, batchSize: 256, uBatchSize: 64 }
    const t5Params = { contextSize: 256, batchSize: 128, uBatchSize: 32 }
    mockAxios
      .onGet(`/model-entries/${bertModel.id}/chat-params`)
      .reply(200, { ...settings, ...bertParams })
    mockAxios
      .onGet(`/model-entries/${t5Model.id}/chat-params`)
      .reply(200, { ...settings, ...t5Params })
    mockAxios.onGet(`/model-entries/${ttsModel.id}/chat-params`).reply(200, {
      ...settings,
      ttsDescription: 'A ${emotion} voice narrates slowly.',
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
    expect(chatApi.postEncoder.mock.calls[0][0]).toMatchObject({
      ...bertParams,
      modelEntryId: bertModel.id,
    })
    expect(chatApi.postEncoder.mock.calls[1][0]).toMatchObject({
      ...t5Params,
      modelEntryId: t5Model.id,
    })
    expect(chatApi.postEncoder.mock.calls[0][1]).toEqual({
      applyTemplate: false,
      withEmbeddings: true,
    })
    expect(chatApi.postEncoder.mock.calls[1][1]).toEqual({
      applyTemplate: false,
      withEmbeddings: true,
    })
    expect(chatApi.postEncoder.mock.calls[1][0].messages[0].content).toBe(
      'A happy voice narrates slowly.',
    )
    expect(chatApi.postClassifier).toHaveBeenCalledWith(
      { embeddings: [[0.25, 0.75]] },
      'bert-go-emotion',
    )
    expect(chatApi.postTts).toHaveBeenCalled()
    const ttsRequest = chatApi.postTts.mock.calls[0][0]
    expect(ttsRequest.modelEntryId).toBe(ttsModel.id)
    expect(store.state.selectedModelId).toBe(chatModel.id)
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
    mockAxios.onPost('/chat/completions').reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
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
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, bertModel, t5Model, ttsModel])
    mockAxios.onGet('/model-entries/feature-slots').reply(200, fullFeatureSlots)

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

  it('offers Chat Flow only with a registered encoder and at least two chat models', async () => {
    const wrapper = mountHomeView()
    const secondChat: ModelEntry = {
      ...chatModel,
      id: 30,
      label: 'Second chat model',
    }
    try {
      await flushPromises()
      expect(wrapper.findComponent(ChatFlowDialog).exists()).toBe(false)
      store.commit(T.SET_MODELS, [chatModel, secondChat])
      await flushPromises()
      expect(wrapper.findComponent(ChatFlowDialog).exists()).toBe(false)
      store.commit(T.SET_MODELS, [chatModel, bertModel])
      await flushPromises()
      expect(wrapper.findComponent(ChatFlowDialog).exists()).toBe(false)
      store.commit(T.SET_MODELS, [chatModel, secondChat, bertModel])
      await flushPromises()
      expect(wrapper.findComponent(ChatFlowDialog).exists()).toBe(true)
    } finally {
      wrapper.unmount()
    }
  })

  it.each([null, 200, 400])(
    'switches after scoring the reply with Parler status %s',
    async (ttsStatus) => {
      const secondChat: ModelEntry = {
        ...chatModel,
        id: 30,
        label: 'Second chat model',
      }
      const rule: ChatFlowRule = {
        id: 1,
        previousModels: [{ modelId: chatModel.id, join: 'AND' }],
        emotions: [
          { category: 'anger', operator: 'GT', threshold: 30, join: 'AND' },
        ],
        targetModelId: secondChat.id,
      }
      const entries = [chatModel, secondChat, bertModel]
      if (ttsStatus !== null) {
        entries.push(ttsModel)
        mockAxios.onGet('/model-entries/feature-slots').reply(200, {
          ...disabledSpeech,
          bertModelId: bertModel.id,
          ttsModelId: ttsModel.id,
        })
        mockAxios
          .onPost('/chat/tts')
          .reply(
            ttsStatus,
            ttsStatus === 200
              ? 'AQI='
              : { message: 'Speech generation failed' },
          )
      }
      mockAxios.onGet('/model-entries').reply(200, entries)
      mockAxios.onGet('/chat-flow').reply(200, [rule])
      mockAxios
        .onGet('/model-entries/30/chat-params')
        .reply(200, { ...settings, temperature: 0.45 })
      mockAxios.onPost('/model-entries/30/load').reply(204)
      mockAxios.onPost('/chat/encoder').reply(
        200,
        JSON.stringify({
          result: { embeddings: [[0.25, 0.75]], n_tokens: 1, n_embd: 2 },
        }),
      )
      mockAxios
        .onPost('/chat/classifier')
        .reply(200, JSON.stringify({ anger: 45.2 }))

      const wrapper = mountHomeView()
      try {
        await flushPromises()
        const input = wrapper.getComponent(ChatInput)
        await input.vm.$emit('send-message', 'Classify the next reply')
        await vi.waitFor(() => expect(store.state.requestPending).toBe(false))

        const encoderCall = chatApi.postEncoder.mock.calls[0][0]
        expect(encoderCall.modelEntryId).toBe(bertModel.id)
        expect(encoderCall.messages).toEqual([
          { role: 'user', content: 'Mocked response' },
        ])
        const posts = mockAxios.history.post.map(({ url }) => url)
        expect(chatApi.postTts).toHaveBeenCalledTimes(
          ttsStatus === null ? 0 : 1,
        )
        expect(posts.indexOf('/model-entries/30/load')).toBeGreaterThan(
          posts.lastIndexOf(
            ttsStatus === null ? '/chat/classifier' : '/chat/tts',
          ),
        )
        if (ttsStatus === 400)
          expect(snackbarState.message).toContain('Speech generation failed')
        expect(store.state.selectedModelId).toBe(secondChat.id)
        expect(store.state.temperature).toBe(0.45)
        expect(store.state.chatList.at(-1)?.emotion).toEqual({ anger: 45.2 })

        await input.vm.$emit('send-message', 'Use the new model')
        await vi.waitFor(() => expect(store.state.requestPending).toBe(false))
        expect(chatApi.postCompletions.mock.calls[1][0].modelEntryId).toBe(
          secondChat.id,
        )
      } finally {
        wrapper.unmount()
      }
    },
  )

  it('fetches the saved model selection', async () => {
    mountHomeView()
    await flushPromises()

    expect(modelApi.getSelection).toHaveBeenCalled()
  })
  it('restores the associated model and transcript from a saved state', async () => {
    const otherModel: ModelEntry = {
      ...chatModel,
      id: 30,
      label: 'Other chat model',
    }
    mockAxios.onGet('/model-entries').reply(200, [chatModel, otherModel])
    mockAxios.onPost('/chat-states/6/restore').reply(200, {
      id: 6,
      chatParams: {
        ...settings,
        modelEntryId: otherModel.id,
        temperature: 0.5,
      },
      messages: [{ id: 50, role: 'user', content: 'Saved prompt' }],
    })
    const wrapper = mountHomeView()
    await flushPromises()
    const picker = await openSavedStatePicker(wrapper)
    await picker.vm.$emit('load-state', 6)
    await flushPromises()

    expect(store.state.selectedModelId).toBe(otherModel.id)
    expect(store.state.temperature).toBe(0.5)
    expect(mockAxios.history.put).toHaveLength(0)
    expect(store.state.chatList.map((message) => message.content)).toEqual([
      'Saved prompt',
    ])
  })

  it('replaces the working model catalog when restoring a relational snapshot', async () => {
    const restoredModel = {
      ...chatModel,
      id: 94,
      label: 'Restored registration',
      path: '/models/restored.gguf',
      gpuLayers: 16,
    }
    const profile = {
      ...settings,
      modelEntryId: restoredModel.id,
      temperature: 0.34,
      systemMessage: 'Recovered system prompt',
      scratchPad: 'Recovered notes',
    }
    mockAxios.onPost('/chat-states/6/restore').reply(200, {
      id: 6,
      modelEntryId: restoredModel.id,
      modelEntries: [restoredModel],
      chatParams: profile,
      modelChatParams: { [restoredModel.id]: profile },
      configuration: { featureSlots: disabledSpeech, chatFlow: [] },
      messages: [
        {
          id: 12,
          role: 'assistant',
          content: 'Recovered reply',
          emotion: { anger: 39 },
          audio: ['data:audio/wav;base64,AQI='],
        },
      ],
    })
    mockAxios
      .onPost('/chat-states')
      .reply(200, { id: 8, timestamp: '2026-01-01T00:00:00' })
    const wrapper = mountHomeView()
    await flushPromises()
    const picker = await openSavedStatePicker(wrapper)
    await picker.vm.$emit('load-state', 6)
    await flushPromises()

    expect(wrapper.getComponent(ChatLoadModel).props('models')).toEqual([
      restoredModel,
    ])
    expect(store.state.selectedModelId).toBe(restoredModel.id)
    expect(store.state.chatStateSettings).toBeNull()
    expect(store.state.scratchPad).toBe('Recovered notes')

    await wrapper.getComponent(ApplicationSettings).vm.$emit('save-state')
    await flushPromises()
    const request = mockAxios.history.post.find(
      ({ url }) => url === '/chat-states',
    )!
    expect(JSON.parse(request.data)).toMatchObject({
      modelEntryId: restoredModel.id,
      messages: [
        { role: 'system', content: 'Recovered system prompt' },
        {
          role: 'assistant',
          content: 'Recovered reply',
          emotion: { anger: 39 },
          audio: ['data:audio/wav;base64,AQI='],
        },
      ],
    })
  })

  it('switches and routes within a restored state using its model profiles, feature slots, and rules', async () => {
    const second = { ...chatModel, id: 30, label: 'Second chat model' }
    const firstProfile = {
      ...settings,
      modelEntryId: chatModel.id,
      temperature: 0.27,
      systemMessage: 'First saved prompt',
      scratchPad: 'First saved notes',
    }
    const secondProfile = {
      ...settings,
      modelEntryId: second.id,
      temperature: 0.31,
      systemMessage: 'Second saved prompt',
      scratchPad: 'Second saved notes',
    }
    const slots = {
      ...disabledSpeech,
      bertModelId: bertModel.id,
      ttsModelId: alternateTtsModel.id,
    }
    const rule: ChatFlowRule = {
      id: 1,
      previousModels: [],
      targetModelId: second.id,
      emotions: [
        { category: 'anger', operator: 'GT', threshold: 30, join: 'AND' },
      ],
    }
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, second, bertModel, alternateTtsModel])
    mockAxios.onGet('/model-entries/30/chat-params').reply(200, {
      ...settings,
      temperature: 0.92,
      scratchPad: 'Live notes',
    })
    mockAxios.onPost('/model-entries/10/load').reply(204)
    mockAxios.onPost('/model-entries/30/load').reply(204)
    mockAxios.onPost('/chat/encoder').reply(
      200,
      JSON.stringify({
        result: { embeddings: [[0.25, 0.75]], n_tokens: 1, n_embd: 2 },
      }),
    )
    mockAxios
      .onPost('/chat/classifier')
      .reply(200, JSON.stringify({ anger: 45.2 }))
    mockAxios.onPost('/chat/tts').reply(200, 'AQI=')
    mockAxios
      .onPost('/chat-states')
      .reply(200, { id: 8, timestamp: '2026-01-01T00:00:00' })
    mockAxios.onPost('/chat-states/6/restore').reply(200, {
      id: 6,
      chatParams: firstProfile,
      modelChatParams: {
        [chatModel.id]: firstProfile,
        [second.id]: secondProfile,
      },
      configuration: { featureSlots: slots, chatFlow: [rule] },
      messages: [],
    })
    mockAxios.onPost('/chat-states/7/restore').reply(200, {
      id: 7,
      chatParams: { ...secondProfile, scratchPad: 'Newer notes' },
      modelChatParams: {
        [chatModel.id]: { ...firstProfile, temperature: 0.81 },
      },
      configuration: { featureSlots: disabledSpeech, chatFlow: [] },
      messages: [],
    })

    const wrapper = mountHomeView()
    await flushPromises()
    const picker = await openSavedStatePicker(wrapper)
    const selectModel = async (id: number) => {
      await wrapper.getComponent(ChatLoadModel).vm.$emit('model-selected', id)
      await flushPromises()
    }
    await picker.vm.$emit('load-state', 6)
    await flushPromises()
    expect(store.state.systemMessage).toBe('First saved prompt')
    expect(store.state.scratchPad).toBe('First saved notes')
    await selectModel(second.id)
    expect(store.state.temperature).toBe(0.31)
    expect(store.state.systemMessage).toBe('Second saved prompt')
    expect(store.state.scratchPad).toBe('Second saved notes')
    const controls = wrapper.getComponent(ChatSettings)
    await controls.setValue(
      { ...controls.props('settings'), scratchPad: 'Edited in this chat' },
      'settings',
    )
    await selectModel(chatModel.id)
    expect(store.state.scratchPad).toBe('First saved notes')

    await wrapper
      .getComponent(ChatInput)
      .vm.$emit('send-message', 'Use the saved flow')
    await vi.waitFor(() => expect(store.state.selectedModelId).toBe(second.id))
    expect(chatApi.postTts).toHaveBeenCalledWith(
      expect.objectContaining({ modelEntryId: alternateTtsModel.id }),
    )
    expect(store.state.temperature).toBe(0.31)
    expect(store.state.scratchPad).toBe('Edited in this chat')
    expect(
      mockAxios.history.get.some(
        ({ url }) => url === '/model-entries/30/chat-params',
      ),
    ).toBe(false)
    expect(mockAxios.history.get.some(({ url }) => url === '/chat-flow')).toBe(
      false,
    )

    await wrapper.getComponent(FeatureSlotsDialog).props('saveSlots')!(
      disabledSpeech,
    )
    await wrapper.getComponent(ChatFlowDialog).props('saveRules')!([])
    await wrapper.getComponent(ApplicationSettings).vm.$emit('save-state')
    await flushPromises()
    expect(mockAxios.history.put).toHaveLength(0)
    const saved = mockAxios.history.post.find(
      ({ url }) => url === '/chat-states',
    )!
    expect(JSON.parse(saved.data)).toMatchObject({
      modelEntryId: second.id,
      modelChatParams: {
        [chatModel.id]: firstProfile,
        [second.id]: { scratchPad: 'Edited in this chat' },
      },
      configuration: { featureSlots: disabledSpeech, chatFlow: [] },
    })

    await picker.vm.$emit('load-state', 7)
    await flushPromises()
    expect(store.state.scratchPad).toBe('Newer notes')
    await selectModel(chatModel.id)
    expect(store.state.temperature).toBe(0.81)
  })

  it('selects the next chat model when the current registration is deleted', async () => {
    const fallback: ModelEntry = { ...chatModel, id: 31, label: 'Fallback' }
    mockAxios.onGet('/model-entries').reply(200, [chatModel, fallback])
    mockAxios.onGet('/model-entries/31/chat-params').reply(200, {
      ...settings,
      temperature: 0.43,
    })
    const wrapper = mountHomeView()
    try {
      await flushPromises()
      expect(store.state.selectedModelId).toBe(chatModel.id)
      await wrapper
        .getComponent(ChatLoadModel)
        .vm.$emit('entry-deleted', chatModel.id)
      await flushPromises()
      expect(store.state.models).toEqual([fallback])
      expect(store.state.selectedModelId).toBe(fallback.id)
      expect(store.state.temperature).toBe(0.43)
    } finally {
      wrapper.unmount()
    }
  })
})

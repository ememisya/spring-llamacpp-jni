import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

import { VAppBarNavIcon, VBtn, VLayout, VSelect } from 'vuetify/components'
import HomeView from '@/views/HomeView.vue'
import ApplicationSettings from '@/components/layout/ApplicationSettings.vue'
import SideDrawer from '@/components/layout/SideDrawer.vue'
import ChatBottom from '@/components/chat/ChatBottom.vue'
import ChatInput from '@/components/chat/ChatInput.vue'
import ChatImageDetails from '@/components/chat/ChatImageDetails.vue'
import ChatMessages from '@/components/chat/ChatMessages.vue'
import GoEmotionClassifier from '@/components/chat/GoEmotionClassifier.vue'
import ChatStateSelect from '@/components/chat/ChatStateSelect.vue'
import ChatLoadModel from '@/components/chat/settings/ChatLoadModel.vue'
import ChatFlowDialog from '@/components/chat/settings/ChatFlowDialog.vue'
import FeatureSlotsDialog from '@/components/chat/settings/FeatureSlotsDialog.vue'
import ChatSettings from '@/components/chat/settings/ChatSettings.vue'
import SummaryModelParams from '@/components/chat/settings/SummaryModelParams.vue'

import * as chatApi from '@/utils/chat-inference'
import * as messageMedia from '@/plugins/message-media'
import { patchFeatureSlots } from '@/api/feature-slots'
import * as modelApi from '@/api/model-entry'
import * as memoryApi from '@/utils/memory-usage'
import {
  DEFAULT_SUMMARY_PARAMS,
  DEFAULT_TTS_PARAMS,
  type ChatMessage,
  type ChatTextSettings,
} from '@/types'
import type { ModelEntry, FeatureSlots } from '@/domain'
import type { ChatFlowRuleSettings } from '@/model'
import { disposePinia, type Pinia } from 'pinia'
import { createChatPinia } from '@/store'
import { useChatStore } from '@/store/chatStore'
import { useModelCatalogStore } from '@/store/modelCatalogStore'
import request from '@/utils/request'
import * as frontendConfig from '@/utils/frontend-config'
import { snackbarState } from '@/composables/useSnackbar'
import {
  createChatTurn,
  createImageTurn,
  readChatTurn,
  saveChatTurn,
} from '@/utils/chat-turn'
import { deferred } from '../../utils/deferred'
import { patchRuleFixture } from '../../utils/rule-patch-fixture'
import MockAdapter from 'axios-mock-adapter'

const inferencePaths = {
  '/chat/completions': 'completion',
  '/chat/encoder': 'encoders',
  '/chat/classifier': 'classifiers',
  '/chat/tts': 'speech-clips',
  '/chat/tts/stream': 'speech-stream',
} as const

function inferenceRoute(operation: keyof typeof inferencePaths): RegExp {
  return new RegExp(
    `^/chat/turns/[^/]+/${inferencePaths[operation]}(?:/\\d+)?$`,
  )
}

const speechAdmissionRoute =
  /^\/chat\/turns\/[^/]+\/speech-clips\/\d+\/admission$/

function turnRequest(url?: string) {
  const [, , , id, route, index = '0'] = (url ?? '').split('/')
  const operation = Object.entries(inferencePaths).find(
    ([, path]) => path === route,
  )?.[0]
  return { id, operation, index: Number(index) }
}

function patchedFields(data: string) {
  const patch = JSON.parse(data) as { path: string; value: unknown }[]
  return Object.fromEntries(
    patch.map(({ path, value }) => [path.slice(1), value]),
  )
}

const mockAxios = new MockAdapter(request)
const serverId = '11111111-1111-4111-8111-111111111111'
const restartedServerId = '22222222-2222-4222-8222-222222222222'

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
  ttsParams: DEFAULT_TTS_PARAMS,
}

const alternateTtsModel: ModelEntry = {
  ...ttsModel,
  id: 120,
  label: 'Alternate Parler',
  path: '/models/alternate-tts.gguf',
}
const disabledSpeech: FeatureSlots = {
  fluxEncoderId: null,
  fluxModelId: null,
  fluxVaeId: null,
  fluxClipId: null,
  flux1VaeId: null,
  fluxT5Id: null,
  fluxMistralId: null,
  fluxQwenId: null,
  scenePromptModelId: null,
  fluxPupId: null,
  fluxLoraId: null,
  pocketTtsProjectorId: null,
  qwen3TtsProjectorId: null,
  encoderScope: 'PER_RESPONSE',
  ttsScope: 'PER_SENTENCE',
  loadOrder: 'SEQUENTIAL',
  bertModelId: null,
  t5ModelId: null,
  ttsModelId: null,
  summaryModelId: null,
}
const fullFeatureSlots: FeatureSlots = {
  ...disabledSpeech,
  bertModelId: bertModel.id,
  t5ModelId: t5Model.id,
  ttsModelId: ttsModel.id,
}

describe('HomeView.vue', () => {
  let pinia: Pinia
  let chat: ReturnType<typeof useChatStore>
  let catalog: ReturnType<typeof useModelCatalogStore>

  function initializeStores() {
    pinia = createChatPinia()
    chat = useChatStore(pinia)
    catalog = useModelCatalogStore(pinia)
  }
  let settings: Record<string, unknown>
  let mountedView: VueWrapper | undefined

  beforeEach(() => {
    mockAxios.reset()
    localStorage.removeItem('spring-llamacpp-jni')
    initializeStores()
    saveChatTurn(null)
    mockAxios.onDelete(/^\/chat\/turns\//).reply(204)
    settings = { ...catalog.chatSettings }
    catalog.selectedModelId = null
    snackbarState.message = ''
    snackbarState.show = false
    mockAxios
      .onPost(inferenceRoute('/chat/completions'))
      .reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios.onGet('/model-entries').reply(200, [chatModel])
    mockAxios.onGet('/feature-slots').reply(200, disabledSpeech)
    mockAxios.onGet('/chat-flow').reply(200, { rules: [] })
    mockAxios
      .onGet('/model-entries/selection')
      .reply(200, { modelEntryId: chatModel.id })
    mockAxios.onGet('/model-entries/10/chat-params').reply(200, settings)
    for (const model of [bertModel, t5Model, ttsModel, alternateTtsModel]) {
      mockAxios
        .onGet(`/model-entries/${model.id}/chat-params`)
        .reply(200, settings)
    }
    for (const model of [ttsModel, alternateTtsModel]) {
      mockAxios
        .onGet(`/model-entries/${model.id}/tts-description-rules`)
        .reply(200, {
          rules: [
            {
              description: 'A clear voice narrates steadily.',
              emotions: [
                { category: 'joy', operator: 'GT', threshold: 0, join: 'AND' },
              ],
            },
          ],
        })
    }
    mockAxios.onGet('/chat-states').reply(200, [])

    vi.clearAllMocks()

    // Spies on API calls while calling the original code
    vi.spyOn(chatApi, 'completeChat')
    vi.spyOn(chatApi, 'encodeChatInput')
    vi.spyOn(chatApi, 'classifyEmotion')
    vi.spyOn(chatApi, 'synthesizeSpeechClip')
    vi.spyOn(modelApi, 'getSelection')
    vi.spyOn(frontendConfig, 'configureRequest').mockResolvedValue(serverId)
    vi.spyOn(memoryApi, 'subscribeToMemoryUsage').mockReturnValue(
      () => undefined,
    )

    chat.messages = [{ id: 1, role: 'assistant', content: 'Hello World' }]
    chat.requestPending = false
  })

  afterEach(() => {
    if (mountedView?.exists()) mountedView.unmount()
    mountedView = undefined
    disposePinia(pinia)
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
        plugins: [pinia],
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

  it.each([true, false])(
    'compacts the oldest unsummarized messages with includePrevious=%s',
    async (includePrevious) => {
      const summaryModel: ModelEntry = {
        ...chatModel,
        id: 51,
        purpose: 'SUMMARY',
        summaryParams: {
          ...DEFAULT_SUMMARY_PARAMS,
          role: 'assistant',
          lastUserMessage:
            'Preserve dates and decisions. Use ${pastSummaries}.',
          triggerPercent: 68,
          batchPercent: 22,
          includePrevious,
        },
      }
      mockAxios.onGet('/model-entries').reply(200, [chatModel, summaryModel])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...disabledSpeech,
        summaryModelId: summaryModel.id,
      })
      mockAxios.onGet(`/model-entries/${chatModel.id}/chat-params`).reply(200, {
        ...settings,
        contextSize: 100,
      })
      mockAxios
        .onGet(`/model-entries/${summaryModel.id}/chat-params`)
        .reply(200, {
          ...settings,
          systemMessage: 'Summarize this conversation.',
        })
      chat.messages = [
        { id: 1, role: 'user', content: 'Already summarized' },
        { id: 2, role: 'assistant', content: 'Also summarized' },
        { id: 3, role: 'user', content: 'First new original' },
        {
          id: 33,
          role: 'assistant',
          content: 'Generated image',
          imagePng: 'iVBORw0KGgo=',
          imageDetails: { prompt: 'A mountain' },
        },
        { id: 4, role: 'assistant', content: 'Second new original' },
        { id: 5, role: 'user', content: 'Still outside the compacted span' },
      ]
      chat.addSummary({
        id: 'earlier',
        content: 'Earlier summary',
        messageIds: [1],
      })
      chat.addSummary({
        id: 'second-earlier',
        content: 'Second earlier summary',
        messageIds: [2],
      })
      mockAxios.onPost('/chat/token-count').reply(({ data }) => {
        const { messages: prompt } = JSON.parse(data)
        return [200, prompt[0]?.role === 'system' ? 68 : prompt.length * 12]
      })
      mockAxios
        .onPost(/^\/chat\/turns\/[^/]+\/summary$/)
        .reply(200, 'New summary')
      const wrapper = mountHomeView(undefined, { Teleport: true })
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Next turn')
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())

      const summaryRequest = mockAxios.history.post.find(({ url }) =>
        url?.endsWith('/summary'),
      )!
      const compacting = JSON.parse(summaryRequest.data)
      expect(compacting.modelEntryId).toBe(summaryModel.id)
      expect(compacting.chatModelId).toBe(chatModel.id)
      expect(compacting.messages).toEqual([
        { role: 'system', content: 'Summarize this conversation.' },
        ...(includePrevious
          ? [
              { role: 'user', content: 'Earlier summary' },
              { role: 'user', content: 'Second earlier summary' },
            ]
          : []),
        { role: 'user', content: 'First new original' },
        { role: 'assistant', content: 'Second new original' },
        {
          role: 'user',
          content: includePrevious
            ? 'Preserve dates and decisions. Use Earlier summary\n\nSecond earlier summary.'
            : 'Preserve dates and decisions. Use .',
        },
      ])
      expect(
        vi.mocked(chatApi.completeChat).mock.calls[0]?.[0].messages.slice(1),
      ).toEqual([
        ...(includePrevious
          ? []
          : [
              { role: 'assistant', content: 'Earlier summary' },
              { role: 'assistant', content: 'Second earlier summary' },
            ]),
        { role: 'assistant', content: 'New summary' },
        { role: 'user', content: 'Still outside the compacted span' },
        { role: 'user', content: 'Next turn' },
      ])
      const compactedPrompt = vi.mocked(chatApi.completeChat).mock.calls[0]?.[0]
        .messages
      expect(
        mockAxios.history.post.some(
          ({ url, data }) =>
            url === '/chat/token-count' &&
            JSON.stringify(JSON.parse(data).messages) ===
              JSON.stringify(compactedPrompt),
        ),
      ).toBe(true)
      expect(chat.summaries.map(({ messageIds }) => messageIds)).toEqual(
        includePrevious ? [[], [], [1, 2, 3, 4]] : [[1], [2], [3, 4]],
      )
      expect(chat.summaries.at(-1)?.details).toEqual({
        modelId: summaryModel.id,
        model: summaryModel.label,
        batchPercent: 22,
        contextPercent: includePrevious ? 48 : 24,
      })
      expect(chat.messages.slice(0, 6).map(({ id }) => id)).toEqual([
        1, 2, 3, 33, 4, 5,
      ])
      expect(wrapper.find('.image-bubble .bubble-actions').exists()).toBe(false)
      for (const { data } of mockAxios.history.post.filter(
        ({ url }) => url === '/chat/token-count',
      )) {
        expect(data).not.toContain('Generated image')
        expect(data).not.toContain('A mountain')
      }
      const indicator = wrapper.get('[aria-label="Edit message group summary"]')
      await indicator.trigger('click')
      const editor = wrapper.get('[role="dialog"] textarea')
      await editor.setValue('Updated summary')
      const edited = chat.summaries.find(({ messageIds }) =>
        messageIds.includes(1),
      )
      expect(edited?.content).toBe('Updated summary')
      chat.updateMessage(1, 'Edited original')
      expect(edited?.content).toBe('Updated summary')
      chat.deleteMessage(1)
      expect(
        chat.summaries.map(({ content, messageIds }) => ({
          content,
          messageIds,
        })),
      ).toEqual(
        includePrevious
          ? [
              { content: 'Earlier summary', messageIds: [] },
              { content: 'Second earlier summary', messageIds: [] },
              { content: 'Updated summary', messageIds: [2, 3, 4] },
            ]
          : [
              { content: 'Second earlier summary', messageIds: [2] },
              { content: 'New summary', messageIds: [3, 4] },
            ],
      )
    },
  )

  it.each(['bubble', 'manager'])(
    'opens the original summary model from the %s and saves edits to that model',
    async (source) => {
      const model: ModelEntry = {
        ...chatModel,
        id: 51,
        purpose: 'SUMMARY',
        label: 'Renamed model',
        summaryParams: { ...DEFAULT_SUMMARY_PARAMS, batchPercent: 30 },
      }
      const active = { ...model, id: 52, label: 'Current summarizer' }
      mockAxios.onGet('/model-entries').reply(200, [chatModel, model, active])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...disabledSpeech,
        summaryModelId: active.id,
      })
      mockAxios.onGet('/model-entries/51/chat-params').reply(200, settings)
      const updated = { ...DEFAULT_SUMMARY_PARAMS, batchPercent: 35 }
      mockAxios
        .onPatch('/model-entries/51')
        .reply(200, { ...model, summaryParams: updated })
      const details = {
        modelId: 51,
        model: 'Original name',
        contextPercent: 26.5,
        batchPercent: 22,
      }
      chat.addSummary({
        id: 'saved',
        messageIds: [1],
        content: 'Notes',
        details,
      })
      const wrapper = mountHomeView(undefined, { Teleport: true })
      await flushPromises()
      if (source === 'bubble') {
        await wrapper
          .get('[aria-label="Edit message group summary"]')
          .trigger('click')
      } else {
        await wrapper
          .getComponent(ApplicationSettings)
          .vm.$emit('manage-summaries')
      }
      await flushPromises()
      const info = wrapper.get('.summary-model')
      expect(info.text()).toContain('Original name')
      expect(info.text()).toContain('26.5% of context included')
      expect(info.text()).toContain('Target 22%')
      await wrapper
        .findAll('button')
        .find((button) => button.text() === 'Parameters')!
        .trigger('click')
      await flushPromises()
      expect(wrapper.get('.parameters-only').text()).toContain('Renamed model')
      const editor = wrapper.getComponent(SummaryModelParams)
      expect(editor.props('params').batchPercent).toBe(30)
      editor.vm.$emit('update:params', updated)
      await flushPromises()
      expect(mockAxios.history.patch[0]?.url).toBe('/model-entries/51')
      expect(JSON.parse(mockAxios.history.patch[0]!.data)).toEqual([
        { op: 'replace', path: '/summaryParams/batchPercent', value: 35 },
      ])
      expect(chat.summaries[0]?.details).toEqual(details)
      expect(catalog.summaryModelId).toBe(active.id)
    },
  )

  it('pauses compaction at the threshold until its setting changes', async () => {
    const summaryModel: ModelEntry = {
      ...chatModel,
      id: 51,
      purpose: 'SUMMARY',
      summaryParams: { ...DEFAULT_SUMMARY_PARAMS, triggerPercent: 70 },
    }
    mockAxios.onGet('/model-entries').reply(200, [chatModel, summaryModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      summaryModelId: summaryModel.id,
    })
    mockAxios.onGet('/model-entries/10/chat-params').reply(200, {
      ...settings,
      contextSize: 100,
    })
    mockAxios.onGet('/model-entries/51/chat-params').reply(200, settings)
    mockAxios.onPost('/chat/token-count').reply(({ data }) => {
      const { messages: prompt } = JSON.parse(data)
      if (prompt[0]?.role !== 'system') return [200, 30]
      return [
        200,
        prompt.some(({ content }: ChatMessage) => content === 'Compact summary')
          ? 70
          : 80,
      ]
    })
    mockAxios
      .onPost(/^\/chat\/turns\/[^/]+\/summary$/)
      .reply(200, 'Compact summary')
    chat.addMessage({ id: 1, role: 'user', content: 'Earlier text' })
    const wrapper = mountHomeView()
    await flushPromises()

    const summaryCalls = () =>
      mockAxios.history.post.filter(({ url }) => url?.endsWith('/summary'))
    const send = async (text: string) => {
      await wrapper.getComponent(ChatInput).vm.$emit('send-message', text)
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
    }
    await send('First turn')
    expect(summaryCalls()).toHaveLength(1)
    expect(chat.summaryPause).toEqual({
      modelId: summaryModel.id,
      triggerPercent: 70,
    })
    await send('Second turn')
    expect(summaryCalls()).toHaveLength(1)

    catalog.onParamsSaved({
      ...summaryModel,
      summaryParams: { ...DEFAULT_SUMMARY_PARAMS, triggerPercent: 65 },
    })
    await send('Third turn')
    expect(summaryCalls()).toHaveLength(2)
  })

  it.each([
    ['Truncate encoder input', 'BERT', 20],
    ['Grow context and retry', 'T5', 40],
    ['Skip encoder request', 'T5', 40],
  ] as const)(
    'handles %s when %s reaches its context limit',
    async (choice, model, id) => {
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, bertModel, t5Model, ttsModel])
      mockAxios.onGet('/feature-slots').reply(200, fullFeatureSlots)
      mockAxios
        .onGet(`/model-entries/${id}/chat-params`)
        .reply(200, { ...settings, contextSize: 8 })
      mockAxios
        .onPatch(`/model-entries/${id}/chat-params`)
        .reply(200, { ...settings, contextSize: 14 })
      const reply = 'This is the complete reply.'
      mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(({ data }) => {
        const input = JSON.parse(data)
        if (
          input.modelEntryId === id &&
          input.chatParams.contextSize === 8 &&
          !input.truncateEncoderInput
        )
          return [
            422,
            JSON.stringify({
              promptTokens: 14,
              contextSize: 8,
              modelContextSize: 512,
            }),
          ]
        return [
          200,
          JSON.stringify({
            result: { embeddings: [[1]], n_tokens: 1, n_embd: 1 },
          }),
        ]
      })
      mockAxios
        .onPost(inferenceRoute('/chat/classifier'))
        .reply(200, JSON.stringify({ joy: 90 }))
      mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')

      const wrapper = mountHomeView(undefined, { Teleport: true })
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      const choiceButton = () =>
        wrapper.findAll('button').find((button) => button.text() === choice)
      await vi.waitFor(() => expect(choiceButton()?.exists()).toBe(true))
      expect(wrapper.text()).toContain(`${model} needs 14 tokens`)
      expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
      await choiceButton()!.trigger('click')
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())

      const attempts = vi
        .mocked(chatApi.encodeChatInput)
        .mock.calls.filter(([request]) => request.modelEntryId === id)
      expect(attempts).toHaveLength(choice === 'Skip encoder request' ? 1 : 2)
      if (choice === 'Truncate encoder input') {
        expect(attempts[1][0]).toMatchObject({
          truncateEncoderInput: true,
          chatParams: { contextSize: 8 },
        })
        expect(attempts[1][0].messages).toEqual(attempts[0][0].messages)
      }
      if (choice === 'Grow context and retry') {
        expect(JSON.parse(mockAxios.history.patch[0].data)).toEqual([
          { op: 'test', path: '/contextSize', value: 8 },
          { op: 'replace', path: '/contextSize', value: 14 },
        ])
        expect(attempts[1][0]).toMatchObject({
          truncateEncoderInput: false,
          chatParams: { contextSize: 14 },
        })
      } else {
        expect(mockAxios.history.patch).toHaveLength(0)
      }
      const [speech] = vi.mocked(chatApi.synthesizeSpeechClip).mock.calls[0]
      expect(speech.messages[0].content).toBe(reply.toLowerCase())
      expect(speech).not.toHaveProperty('truncateEncoderInput')
      expect(speech.embeddings).toEqual(
        choice === 'Skip encoder request' ? undefined : [[1]],
      )
      expect(chat.messages.at(-1)?.content).toBe(reply)
    },
  )

  it.each(['PER_SENTENCE', 'PER_RESPONSE'] as const)(
    'sends only the speech inputs for %s when Chat Flow is off',
    async (encoderScope) => {
      const texts = ['A first sentence.', 'A second sentence.']
      const reply = texts.join(' ')
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, bertModel, t5Model, ttsModel])
      mockAxios
        .onGet('/feature-slots')
        .reply(200, { ...fullFeatureSlots, encoderScope })
      mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(
        200,
        JSON.stringify({
          result: { embeddings: [[1]], n_tokens: 1, n_embd: 1 },
        }),
      )
      mockAxios
        .onPost(inferenceRoute('/chat/classifier'))
        .reply(200, JSON.stringify({ joy: 90 }))
      mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(
        vi
          .mocked(chatApi.encodeChatInput)
          .mock.calls.map(([request]) => request.messages[0].content),
      ).toEqual([
        ...(encoderScope === 'PER_SENTENCE' ? texts : [reply]),
        'A clear voice narrates steadily.',
      ])
    },
  )

  it.each([
    {
      stage: 'WEIGHTS',
      model: t5Model,
      message:
        'Ran out of memory loading the model weights for T5. Context size only affects inference after the weights load.',
    },
    {
      stage: 'CONTEXT',
      model: ttsModel,
      message:
        'Ran out of memory creating or running the inference context for Parler. A smaller context or batch size may help.',
    },
  ])(
    'shows the affected model and guidance for a $stage memory error',
    async ({ stage, model, message }) => {
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, bertModel, t5Model, ttsModel])
      mockAxios
        .onGet('/feature-slots')
        .reply(200, { ...fullFeatureSlots, loadOrder: 'CONCURRENT' })
      const failure = JSON.stringify({
        code: 'MODEL_OUT_OF_MEMORY',
        modelId: model.id,
        modelLabel: model.label,
        stage,
        message,
      })
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(({ data }) =>
        stage === 'WEIGHTS' && JSON.parse(data).modelEntryId === model.id
          ? [500, failure]
          : [
              200,
              JSON.stringify({
                result: { embeddings: [[1]], n_tokens: 1, n_embd: 1 },
              }),
            ],
      )
      mockAxios
        .onPost(inferenceRoute('/chat/classifier'))
        .reply(200, JSON.stringify({ joy: 90 }))
      mockAxios
        .onPost(inferenceRoute('/chat/tts'))
        .reply(
          stage === 'CONTEXT' ? 500 : 200,
          stage === 'CONTEXT' ? failure : 'AQI=',
        )

      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(snackbarState.color).toBe('warning')
      expect(snackbarState.message).toContain(message)
      expect(chat.messages.at(-1)?.content).toBe('Mocked response')
      expect(Boolean(chat.messages.at(-1)?.audio?.length)).toBe(
        stage === 'WEIGHTS',
      )
    },
  )

  it.each([
    { action: 'Retry with lower limit', usingMemoryTarget: false },
    { action: 'Retry with lower limit', usingMemoryTarget: true },
    { action: 'Stop turn', usingMemoryTarget: false },
  ])(
    'offers $action when concurrent speech runs out of memory (GPU target: $usingMemoryTarget)',
    async ({ action, usingMemoryTarget }) => {
      const speech = {
        ...ttsModel,
        gpuLayers: -1,
        ttsParams: {
          ...DEFAULT_TTS_PARAMS,
          concurrentContexts: usingMemoryTarget ? 1 : 6,
          gpuMemoryBudgetMiB: usingMemoryTarget ? 7885 : null,
        },
      }
      mockAxios.onGet('/model-entries').reply(200, [chatModel, speech])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...disabledSpeech,
        ttsModelId: ttsModel.id,
      })
      mockAxios.onPatch(`/model-entries/${ttsModel.id}`).reply(200, {
        ...speech,
        ttsParams: DEFAULT_TTS_PARAMS,
      })
      const clipCount = usingMemoryTarget ? 12 : 6
      const reply = Array.from(
        { length: clipCount },
        () => 'Read this sentence.',
      ).join(' ')
      const memoryFailure = {
        code: 'MODEL_OUT_OF_MEMORY',
        stage: 'CONTEXT',
        modelLabel: ttsModel.label,
        concurrentSpeechContexts: clipCount,
        message: 'Native allocation failed.',
      }
      mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
      mockAxios.onPost(inferenceRoute('/chat/tts')).reply(({ data, url }) => {
        const { index } = turnRequest(url)
        const contexts = JSON.parse(data).ttsParams.concurrentContexts
        if (contexts === clipCount && index === 1) {
          return [500, JSON.stringify(memoryFailure)]
        }
        return [200, 'AQI=']
      })
      const failedClip = deferred<[number, string]>()
      if (usingMemoryTarget) {
        mockAxios.onPost(speechAdmissionRoute).reply(204)
        mockAxios
          .onGet(inferenceRoute('/chat/tts'))
          .reply(({ url }) =>
            turnRequest(url).index === 1 ? failedClip.promise : [200, 'AQI='],
          )
      }

      const wrapper = mountHomeView(undefined, { Teleport: true })
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      if (usingMemoryTarget) {
        await vi.waitFor(() =>
          expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledTimes(clipCount),
        )
        failedClip.resolve([500, JSON.stringify(memoryFailure)])
      }
      const button = () =>
        wrapper.findAll('button').find((button) => button.text() === action)
      await vi.waitFor(() => expect(button()?.exists()).toBe(true))
      expect(wrapper.text()).toContain(
        `up to ${clipCount} speech contexts active`,
      )
      const turn = readChatTurn()!
      const before = vi.mocked(chatApi.synthesizeSpeechClip).mock.calls
      expect(before).toHaveLength(clipCount)
      expect(
        before.every(
          ([request]) =>
            request.ttsParams.concurrentContexts === clipCount &&
            request.ttsParams.gpuMemoryBudgetMiB ===
              (usingMemoryTarget ? 7885 : null),
        ),
      ).toBe(true)

      if (action === 'Retry with lower limit') {
        const field = wrapper.get('.v-number-input input')
        await field.setValue('2')
        await field.trigger('blur')
      }
      await button()!.trigger('click')
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(wrapper.text()).not.toContain('Parler ran out of memory')
      const calls = vi.mocked(chatApi.synthesizeSpeechClip).mock.calls
      if (action === 'Retry with lower limit') {
        expect(patchedFields(mockAxios.history.patch[0].data)).toEqual({
          'ttsParams/concurrentContexts': 2,
          'ttsParams/gpuMemoryBudgetMiB': null,
        })
        expect(calls).toHaveLength(clipCount + 1)
        expect(calls.at(-1)?.[0]).toMatchObject({
          ttsParams: { concurrentContexts: 2, gpuMemoryBudgetMiB: null },
        })
        expect(calls.at(-1)?.[1]).toMatchObject({ id: turn.id, index: 1 })
        expect(chat.messages.at(-1)).toMatchObject({
          content: reply,
          role: 'assistant',
        })
        expect(chat.messages.at(-1)?.audio).toHaveLength(clipCount)
      } else {
        expect(mockAxios.history.patch).toHaveLength(0)
        expect(calls).toHaveLength(6)
        expect(chat.messages.at(-1)?.content).toBe('Read this aloud')
        await vi.waitFor(() =>
          expect(mockAxios.history.delete[0]?.url).toBe(
            `/chat/turns/${turn.id}/generation`,
          ),
        )
      }
      expect(chatApi.completeChat).toHaveBeenCalledOnce()
    },
  )

  it('bolds a sentence when its clip finishes while another clip is pending', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
      ttsScope: 'PER_SENTENCE',
    })
    const reply = 'First sentence. Second sentence.'
    const clips = [deferred<[number, string]>(), deferred<[number, string]>()]
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
    mockAxios
      .onPost(inferenceRoute('/chat/tts'))
      .reply(({ url }) => clips[turnRequest(url).index]!.promise)

    const wrapper = mountHomeView()
    try {
      await flushPromises()
      await wrapper.getComponent(ChatInput).vm.$emit('send-message', 'Speak')
      await vi.waitFor(() =>
        expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledTimes(2),
      )
      const messages = wrapper.getComponent(ChatMessages)
      await messages.get('.typing-toggle').trigger('click')
      const preview = messages.get('.preview-text')
      expect(preview.text()).toBe(reply)
      expect(preview.find('strong').exists()).toBe(false)

      clips[1]!.resolve([200, 'AwQ='])
      await flushPromises()
      expect(preview.get('strong').text()).toBe('Second sentence.')
      expect(messages.props('typing')).toBe(true)

      clips[0]!.resolve([200, 'AQI='])
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(chat.messages.at(-1)?.audio).toHaveLength(2)
    } finally {
      for (const clip of clips) clip.resolve([200, 'AQI='])
    }
  })

  it('admits one clip at a time and pauses after a single refusal', async () => {
    mockAxios.onGet('/model-entries').reply(200, [
      chatModel,
      {
        ...ttsModel,
        gpuLayers: -1,
        ttsParams: { ...DEFAULT_TTS_PARAMS, gpuMemoryBudgetMiB: 7885 },
      },
    ])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
    })
    const reply =
      'First sentence. Second sentence. Third sentence. Fourth sentence.'
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
    const first = deferred<[number, string]>()
    const second = deferred<[number, string]>()
    const third = deferred<[number, string]>()
    const admission = deferred<[number]>()
    const attempts: number[] = []
    const refusal = [
      429,
      { code: 'SPEECH_CAPACITY_REACHED' },
      { 'retry-after': '120' },
    ] as const
    mockAxios.onPost(speechAdmissionRoute).reply(({ url }) => {
      const { index } = turnRequest(url)
      attempts.push(index)
      if (index === 0) return admission.promise
      const count = attempts.filter((attempt) => attempt === index).length
      return index >= 2 && count === 1 ? [...refusal] : [204]
    })
    mockAxios.onGet(inferenceRoute('/chat/tts')).reply(({ url }) => {
      const { index } = turnRequest(url)
      if (index === 0) return first.promise
      if (index === 1) return second.promise
      if (index === 2) return third.promise
      return [200, 'AQI=']
    })

    const wrapper = mountHomeView()
    try {
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      await vi.waitFor(() => expect(attempts).toEqual([0]))
      await flushPromises()
      expect(attempts).toEqual([0])
      admission.resolve([204])
      await vi.waitFor(() => expect(attempts).toEqual([0, 1, 2]))
      await flushPromises()
      expect(attempts).toEqual([0, 1, 2])

      first.resolve([200, 'AQI='])
      await vi.waitFor(() => expect(attempts).toEqual([0, 1, 2, 2, 3]))
      await flushPromises()
      expect(attempts).toEqual([0, 1, 2, 2, 3])

      second.resolve([200, 'AQI='])
      await vi.waitFor(() => expect(attempts).toEqual([0, 1, 2, 2, 3, 3]))
      expect(chat.requestPending).toBe(true)
      third.resolve([200, 'AQI='])
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(attempts).toEqual([0, 1, 2, 2, 3, 3])
      expect(chat.messages.at(-1)).toMatchObject({ content: reply })
      expect(chat.messages.at(-1)?.audio).toHaveLength(4)
      expect(snackbarState.show).toBe(false)
    } finally {
      admission.resolve([204])
      first.resolve([200, 'AQI='])
      second.resolve([200, 'AQI='])
      third.resolve([200, 'AQI='])
    }
  })

  it('keeps the text reply when no speech request is active to trigger a retry', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
    })
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(429, {
      code: 'SPEECH_CAPACITY_REACHED',
      message: 'Speech contexts are busy',
    })
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper
      .getComponent(ChatInput)
      .vm.$emit('send-message', 'Read this aloud')
    await vi.waitFor(() => expect(readChatTurn()).toBeNull())

    expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledOnce()
    expect(chat.messages.at(-1)?.content).toBe('Mocked response')
    expect(chat.messages.at(-1)?.audio).toBeUndefined()
    expect(snackbarState.message).toContain('Speech contexts are busy')
  })

  it.each(['PER_SENTENCE', 'PER_RESPONSE'] as const)(
    'streams speech in %s and stores one WAV',
    async (ttsScope) => {
      const bySentence = ttsScope === 'PER_SENTENCE'
      const reply =
        'First sentence. Second sentence. Third sentence. Fourth sentence.'
      const speech = {
        ...ttsModel,
        ttsParams: {
          ...DEFAULT_TTS_PARAMS,
          streamGeneration: true,
          concurrentContexts: 5,
          gpuMemoryBudgetMiB: 7885,
          playSteps: 96,
          stride: 8192,
          repeatPenalty: 1.15,
        },
      }
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, bertModel, t5Model, speech])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...fullFeatureSlots,
        encoderScope: bySentence ? 'PER_RESPONSE' : 'PER_SENTENCE',
        ttsScope,
        loadOrder: 'CONCURRENT',
      })
      mockAxios
        .onGet(`/model-entries/${ttsModel.id}/tts-description-rules`)
        .reply(200, {
          rules: [
            {
              description: 'An excited voice.',
              emotions: [
                { category: 'joy', operator: 'GT', threshold: 40, join: 'AND' },
              ],
            },
            {
              description: 'A serious voice.',
              emotions: [
                {
                  category: 'anger',
                  operator: 'GT',
                  threshold: 40,
                  join: 'AND',
                },
              ],
            },
          ],
        })
      mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(({ data }) => {
        const {
          messages: [{ content }],
        } = JSON.parse(data)
        const values: Record<string, number> = {
          [reply]: 50,
          'First sentence.': 50,
          'Second sentence.': 80,
          'Third sentence.': 0,
          'Fourth sentence.': 60,
          'An excited voice.': 1,
          'A serious voice.': 2,
        }
        return [
          200,
          JSON.stringify({
            result: { embeddings: [[values[content]]], n_tokens: 1, n_embd: 1 },
          }),
        ]
      })
      mockAxios.onPost(inferenceRoute('/chat/classifier')).reply(({ data }) => {
        const {
          embeddings: [[score]],
        } = JSON.parse(data)
        return [
          200,
          JSON.stringify(score === 80 ? { anger: score } : { joy: score }),
        ]
      })
      const wav =
        'UklGRiYAAABXQVZFZm10IBAAAAABAAEAESsAAABXAAACABAAZGF0YQIAAAABAg=='
      mockAxios.onPost(inferenceRoute('/chat/tts/stream')).reply(200, wav)

      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read all four sentences')
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())

      const stream = mockAxios.history.post.filter(
        ({ url }) => turnRequest(url).operation === '/chat/tts/stream',
      )
      expect(stream).toHaveLength(1)
      expect(JSON.parse(stream[0].data)).toMatchObject({
        modelEntryId: ttsModel.id,
        speechModels: {
          bertModelId: bertModel.id,
          t5ModelId: t5Model.id,
          ttsModelId: ttsModel.id,
        },
        ttsParams: {
          concurrentContexts: 1,
          gpuMemoryBudgetMiB: null,
          playSteps: 96,
          stride: 8192,
          repeatPenalty: 1.15,
        },
        embeddings: bySentence ? [[[1]]] : [],
        clips: bySentence
          ? [
              { text: 'first sentence.', embeddingIndex: 0 },
              { text: 'second sentence.', embeddingIndex: 0 },
              { text: 'third sentence.', embeddingIndex: 0 },
              { text: 'fourth sentence.', embeddingIndex: 0 },
            ]
          : [{ text: reply.toLowerCase() }],
      })
      expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
      expect(chat.messages.at(-1)?.audio).toEqual([
        `data:audio/wav;base64,${wav}`,
      ])
    },
  )

  it('cancels a running turn and ignores a completion that arrives afterward', async () => {
    let finish!: () => void
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(
      () =>
        new Promise<[number, string]>((resolve) => {
          finish = () => resolve([200, 'Late assistant reply'])
        }),
    )
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper
      .getComponent(ChatInput)
      .vm.$emit('send-message', 'Cancel this turn')
    await vi.waitFor(() => expect(finish).toBeDefined())
    const turn = readChatTurn()!
    try {
      const cancel = wrapper
        .getComponent(ChatMessages)
        .get('button.bubble-action[aria-label="Stop generation"]')
      expect(cancel.find('.mdi-close-circle-outline').exists()).toBe(true)
      await cancel.trigger('click')
      expect(readChatTurn()).toBeNull()
      expect(chat.requestPending).toBe(false)
      expect(wrapper.getComponent(ChatMessages).props('typing')).toBe(false)
      await vi.waitFor(() => {
        const [request] = mockAxios.history.delete
        expect(request.url).toBe(`/chat/turns/${turn.id}/generation`)
        expect(request.headers?.['X-Chat-Server']).toBe(serverId)
      })
    } finally {
      finish()
      await flushPromises()
    }
    expect(chat.messages.at(-1)?.content).toBe('Cancel this turn')
    expect(chatApi.encodeChatInput).not.toHaveBeenCalled()
    expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
  })

  async function openSavedStatePicker(wrapper: VueWrapper) {
    const toolbar = wrapper.getComponent(ApplicationSettings)
    const actions = toolbar
      .findAllComponents(VBtn)
      .find((button) => button.props('icon') === 'mdi-menu-open')
    await actions?.trigger('click')
    const savedStates = toolbar
      .findAllComponents(VBtn)
      .find((button) => button.props('icon') === 'mdi-sync')!
    if (savedStates.attributes('aria-expanded') !== 'true') {
      await savedStates.trigger('click')
    }
    return wrapper.getComponent(ChatStateSelect)
  }

  it('renders the view successfully', () => {
    const wrapper = mountHomeView()
    expect(wrapper.findComponent(HomeView).exists()).toBe(true)
  })

  it('recounts the current prompt after edits, deletes, send, reply, restore, and clear', async () => {
    const profile = { ...settings, contextSize: 100, systemMessage: 'Guide' }
    mockAxios.onGet('/model-entries/10/chat-params').reply(200, profile)
    mockAxios.onPost('/chat-states/6/restore').reply(200, {
      id: 6,
      modelEntryId: chatModel.id,
      modelEntries: [chatModel],
      chatParams: profile,
      modelChatParams: { [chatModel.id]: profile },
      configuration: { featureSlots: disabledSpeech, chatFlow: [] },
      messages: [{ id: 2, role: 'user', content: 'Restored' }],
    })
    mockAxios.onPost('/chat/token-count').reply(({ data }) => {
      const { modelEntryId, messages } = JSON.parse(data)
      expect(modelEntryId).toBe(chatModel.id)
      return [
        200,
        messages.reduce(
          (sum: number, { content }: { content: string }) =>
            sum + content.length,
          0,
        ),
      ]
    })
    let finishReply!: () => void
    const pendingReply = new Promise<void>((resolve) => {
      finishReply = resolve
    })
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(async () => {
      await pendingReply
      return [200, 'Reply']
    })

    const wrapper = mountHomeView()
    try {
      await flushPromises()
      const bottom = wrapper.getComponent(ChatBottom)
      const transcript = wrapper.getComponent(ChatMessages)
      expect(bottom.props('currentTokens')).toBe(16)

      await wrapper.getComponent(ChatInput).vm.$emit('send-message', 'Question')
      await flushPromises()
      expect(transcript.props('typing')).toBe(true)
      expect(bottom.props('currentTokens')).toBe(24)

      await transcript.vm.$emit('update-message-content', {
        id: 1,
        content: 'New',
      })
      await flushPromises()
      expect(bottom.props('currentTokens')).toBe(16)
      await transcript.vm.$emit('delete-message', 1)
      await flushPromises()
      expect(bottom.props('currentTokens')).toBe(13)

      finishReply()
      await vi.waitFor(() => expect(bottom.props('currentTokens')).toBe(18))

      const states = await openSavedStatePicker(wrapper)
      await states.vm.$emit('load-state', 6)
      await flushPromises()
      expect(bottom.props('currentTokens')).toBe(13)

      await wrapper.getComponent(ApplicationSettings).vm.$emit('clear-chat')
      await flushPromises()
      expect(bottom.props('currentTokens')).toBe(5)
      expect(bottom.text()).toContain('5%')
    } finally {
      finishReply()
    }
  })

  it('closes the drawer when its scrim is clicked', async () => {
    const wrapper = mountHomeView()
    const drawer = wrapper.findComponent(SideDrawer)

    await wrapper.findComponent(VAppBarNavIcon).trigger('click')
    expect(drawer.props('drawer')).toBe(true)

    await wrapper.get('.v-navigation-drawer__scrim').trigger('click')
    expect(drawer.props('drawer')).toBe(false)
  })

  it('keeps the drawer open for its overlays and closes it on an outside click', async () => {
    // Keep textarea autosizing out of the attached Happy DOM test.
    const wrapper = mountHomeView(document.body, { ChatSettings: true })
    try {
      await flushPromises()
      const drawer = wrapper.getComponent(SideDrawer)
      const toggle = wrapper.getComponent(VAppBarNavIcon)
      await toggle.trigger('click')
      expect(drawer.props('drawer')).toBe(true)

      const drawerContent = wrapper.get('.side-drawer .v-sheet')
      await drawerContent.trigger('mousedown')
      await drawerContent.trigger('click')
      expect(drawer.props('drawer')).toBe(true)

      await wrapper
        .getComponent(FeatureSlotsDialog)
        .get('button')
        .trigger('click')
      await flushPromises()
      const overlay = document.querySelector('[data-drawer-overlay]')!
      expect(overlay.querySelector('[role="tablist"]')).toBeNull()
      expect(overlay.textContent).toContain('Model load order')
      overlay.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }))
      overlay.dispatchEvent(new MouseEvent('click', { bubbles: true }))
      await new Promise((resolve) => setTimeout(resolve, 0))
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

    expect(homeView.get('#chat-messages').findAll('.v-list-item')).toHaveLength(
      0,
    )
  })

  it('replaces existing summaries and uses imported links in the model context', async () => {
    const summarizer: ModelEntry = {
      ...chatModel,
      id: 51,
      purpose: 'SUMMARY',
      summaryParams: { ...DEFAULT_SUMMARY_PARAMS, role: 'assistant' },
    }
    mockAxios.onGet('/model-entries').reply(200, [chatModel, summarizer])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      summaryModelId: summarizer.id,
    })
    const wrapper = mountHomeView()
    await flushPromises()
    chat.addSummary({ id: 's', messageIds: [1], content: 'Old summary' })
    chat.createSummary('Old draft')
    const messages = [
      { id: 1, role: 'user', content: 'Earlier question' },
      { id: 2, role: 'user', content: 'New question' },
    ]
    const summaries = [
      { id: 's', messageIds: [1], content: 'New summary' },
      { id: 'draft', messageIds: [], content: 'New draft' },
    ]
    const file = new File(
      [JSON.stringify({ messages, summaries })],
      'chat.json',
    )
    wrapper.getComponent(ApplicationSettings).vm.$emit('import-chat', file)
    await flushPromises()

    expect(chat.summaries).toEqual(summaries)
    expect(wrapper.getComponent(ChatMessages).props('summaries')).toEqual(
      summaries,
    )
    const count = mockAxios.history.post.findLast(
      ({ url }) => url === '/chat/token-count',
    )
    expect(JSON.parse(count!.data).messages.slice(1)).toEqual([
      { role: 'assistant', content: 'New summary' },
      { role: 'user', content: 'New question' },
    ])
  })

  it('clears previous summaries and resets editing for a message-only import', async () => {
    const wrapper = mountHomeView()
    await flushPromises()
    const transcript = wrapper.getComponent(ChatMessages)
    await transcript.vm.$emit('edit-message', 1)
    chat.addSummary({ id: 'old', messageIds: [1], content: 'Old summary' })
    chat.summaryPause = { modelId: 25, triggerPercent: 75 }
    const messages = [
      { id: 1, role: 'user', content: 'Imported message' },
      {
        id: 'image',
        role: 'assistant',
        content: 'Generated image',
        imagePng: 'iVBORw0KGgo=',
        imageDetails: { prompt: 'An apple' },
      },
    ]
    const file = new File([JSON.stringify(messages)], 'chat.json')
    const toolbar = wrapper.getComponent(ApplicationSettings)
    toolbar.vm.$emit('import-chat', file)
    await flushPromises()

    expect(chat.messages).toEqual(messages)
    expect(chat.summaries).toEqual([])
    expect(chat.summaryPause).toBeNull()
    expect(transcript.props('editing')).toEqual([])
    expect(transcript.get('.generated-image').attributes('alt')).toBe(
      'An apple',
    )
    expect(catalog.selectedModelId).toBe(chatModel.id)
    expect(snackbarState.color).toBe('success')
    expect(toolbar.props('importDisabled')).toBe(false)
  })

  it('keeps messages and summaries intact when an imported summary has a broken link', async () => {
    const wrapper = mountHomeView()
    await flushPromises()
    chat.addSummary({ id: 'old', messageIds: [1], content: 'Old summary' })
    const oldMessages = chat.messages
    const oldSummaries = chat.summaries
    const file = new File(
      [
        JSON.stringify({
          messages: [{ id: 2, role: 'user', content: 'New message' }],
          summaries: [
            { id: 'new', messageIds: [1], content: 'Missing message' },
          ],
        }),
      ],
      'chat.json',
    )
    wrapper.getComponent(ApplicationSettings).vm.$emit('import-chat', file)
    await flushPromises()
    expect(chat.messages).toBe(oldMessages)
    expect(chat.summaries).toBe(oldSummaries)
    expect(snackbarState.color).toBe('warning')
  })

  it('keeps the current conversation if even one imported message is invalid', async () => {
    const wrapper = mountHomeView()
    await flushPromises()
    const old = chat.messages
    chat.addSummary({ id: 'old', messageIds: [1], content: 'Old summary' })
    const file = new File(
      ['[{"role":"user","content":"Valid"},{"role":"assistant","content":42}]'],
      'chat.json',
    )
    wrapper.getComponent(ApplicationSettings).vm.$emit('import-chat', file)
    await flushPromises()
    expect(chat.messages).toBe(old)
    expect(chat.summaries).toHaveLength(1)
    expect(chat.requestPending).toBe(false)
    expect(snackbarState.color).toBe('warning')
  })

  it.each([false, true])(
    'resumes a single attachment with image-to-image set to %s',
    async (imageToImage) => {
      const request = { prompt: 'Lake', references: ['photo'], imageToImage }
      const pending = createImageTurn(serverId, request, {
        ...chatModel,
        purpose: 'FLUX_2_KLEIN',
        fluxParams: {
          width: 512,
          height: 512,
          steps: 4,
          shift: 6.5,
          guidanceScale: 1,
          seed: 42,
          capacity: 32768,
          strength: 0.75,
        },
      })
      saveChatTurn(pending)
      mockAxios
        .onPost(`/chat/turns/${pending.id}/image`)
        .reply(200, { imagePng: 'iVBORw0KGgoAAAANSUhEUg==', prompt: 'Lake' })
      const wrapper = mountHomeView()
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(
        JSON.parse(
          mockAxios.history.post.find((r) => r.url?.endsWith('/image'))!.data,
        ),
      ).toEqual(request)
      expect(chat.messages.at(-1)?.imageDetails?.imageToImage).toBe(
        imageToImage,
      )
      await wrapper.get('.image-preview').trigger('click')
      const details = wrapper.getComponent(ChatImageDetails)
      expect(details.text()).toContain(
        imageToImage ? 'Initial image' : 'Reference images',
      )
      expect(details.text().includes('Denoising strength')).toBe(imageToImage)
    },
  )

  it('sends and saves the negative prompt for a Klein Base transformer', async () => {
    mockAxios
      .onGet('/model-entries')
      .reply(200, [
        chatModel,
        { ...chatModel, id: 21, purpose: 'FLUX_3_KLEIN_BASE' },
        { ...chatModel, id: 22, purpose: 'FLUX_ENCODER' },
        { ...chatModel, id: 23, purpose: 'FLUX_VAE' },
      ])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      fluxModelId: 21,
      fluxEncoderId: 22,
      fluxVaeId: 23,
    })
    mockAxios
      .onPost(/^\/chat\/turns\/[^/]+\/image$/)
      .reply(200, { imagePng: 'iVBORw0KGgoAAAANSUhEUg==', prompt: 'Blue sky' })
    const wrapper = mountHomeView()
    await flushPromises()
    const input = wrapper.getComponent(ChatInput)
    const field = input.get('input[type="text"]')
    await input.findAll('[role="tab"]')[1].trigger('click')
    await input.get('.negative-prompt input').setValue(' clouds ')
    await field.setValue('Blue sky')
    await field.trigger('keydown', { key: 'Enter' })
    await vi.waitFor(() =>
      expect(chat.messages.at(-1)?.imageDetails?.negativePrompt).toBe('clouds'),
    )
    const request = mockAxios.history.post.find(({ url }) =>
      url?.endsWith('/image'),
    )!
    expect(JSON.parse(request.data)).toEqual({
      prompt: 'Blue sky',
      negativePrompt: 'clouds',
    })
  })

  it('draws the current text scene as one resumable image turn and keeps drafts', async () => {
    const scene = { ...chatModel, id: 24, purpose: 'SCENE_PROMPT' }
    const slots = {
      ...disabledSpeech,
      fluxModelId: 21,
      fluxMistralId: 22,
      fluxVaeId: 23,
    }
    mockAxios
      .onGet('/model-entries')
      .reply(200, [
        chatModel,
        scene,
        { ...chatModel, id: 21, purpose: 'FLUX_2' },
        { ...chatModel, id: 22, purpose: 'FLUX_MISTRAL' },
        { ...chatModel, id: 23, purpose: 'FLUX_VAE' },
      ])
    mockAxios.onGet('/feature-slots').reply(200, slots)
    const sceneResponse = deferred<[number, string]>()
    const imageResponse =
      deferred<[number, { imagePng: string; prompt: string }]>()
    mockAxios.onPost(/\/scene-prompt$/).reply(() => sceneResponse.promise)
    mockAxios.onPost(/\/image$/).reply(() => imageResponse.promise)
    chat.messages = [
      { id: 1, role: 'user', content: 'Previous turn' },
      {
        id: 2,
        role: 'assistant',
        content: 'Generated image',
        imageDetails: { prompt: 'Previous prompt' },
      },
      { id: 3, role: 'user', content: 'Look up' },
      { id: 4, role: 'assistant', content: 'A hawk circles above.' },
    ]
    chat.summaries = [
      { id: 'summary', content: 'We are in the hills.', messageIds: [1] },
    ]
    const wrapper = mountHomeView()
    await flushPromises()
    const input = wrapper.getComponent(ChatInput)
    const dialog = wrapper.getComponent(FeatureSlotsDialog)
    expect(input.find('.draw-scene').exists()).toBe(false)
    await dialog.vm.$emit('slots-saved', {
      ...slots,
      scenePromptModelId: scene.id,
    })
    const field = input.get<HTMLInputElement>('input[type="text"]')
    catalog.modelSettings.systemMessage = 'Set the scene in the mountains.'
    await field.setValue('unsent draft')
    const [textTab, imageTab] = input.findAll('[role="tab"]')
    await imageTab.trigger('click')
    await field.setValue('unsent image prompt')
    await textTab.trigger('click')
    await input.get('.draw-scene').trigger('click')
    await flushPromises()
    const turn = readChatTurn()!
    expect(wrapper.get('#chat-messages').text()).toContain(
      'Writing an image prompt',
    )
    expect(input.get('.draw-scene').attributes('disabled')).toBeDefined()
    expect(
      mockAxios.history.post.some(({ url }) => url?.endsWith('/image')),
    ).toBe(false)
    const request = mockAxios.history.post.find(({ url }) =>
      url?.endsWith('/scene-prompt'),
    )!
    expect(request.url).toBe('/chat/turns/' + turn.id + '/scene-prompt')
    expect(JSON.parse(request.data)).toEqual({
      chatModelSystemMessage: 'Set the scene in the mountains.',
      messages: [
        { role: 'user', content: 'We are in the hills.' },
        { role: 'user', content: 'Look up' },
        { role: 'assistant', content: 'A hawk circles above.' },
      ],
    })
    sceneResponse.resolve([200, '  A hawk over the hills\n'])
    await flushPromises()
    const image = mockAxios.history.post.find(({ url }) =>
      url?.endsWith('/image'),
    )!
    expect(image.url).toBe('/chat/turns/' + turn.id + '/image')
    expect(JSON.parse(image.data)).toEqual({ prompt: 'A hawk over the hills' })
    expect(readChatTurn()).not.toHaveProperty('scene')
    imageResponse.resolve([
      200,
      {
        imagePng: 'iVBORw0KGgo=',
        prompt: 'A hawk gliding over the hills at dusk',
      },
    ])
    await vi.waitFor(() => expect(readChatTurn()).toBeNull())
    expect(chat.messages).toHaveLength(5)
    expect(chat.messages.at(-1)?.imageDetails).toMatchObject({
      modelId: 21,
      prompt: 'A hawk gliding over the hills at dusk',
      originalPrompt: 'A hawk over the hills',
    })
    expect(field.element.value).toBe('unsent draft')
    expect(input.props('image')).toBe(false)
    await imageTab.trigger('click')
    expect(field.element.value).toBe('unsent image prompt')
    expect(chatApi.completeChat).not.toHaveBeenCalled()
    await dialog.vm.$emit('slots-saved', slots)
    expect(input.find('.draw-scene').exists()).toBe(false)
  })

  it('retries only the image request after the scene prompt has been saved', async () => {
    const pending = createImageTurn(serverId, {
      messages: [{ role: 'user', content: 'Look up' }],
      chatModelSystemMessage: 'At sea',
    })
    saveChatTurn(pending)
    const path = '/chat/turns/' + pending.id
    mockAxios.onPost(path + '/scene-prompt').reply(200, 'A starry sky')
    mockAxios.onPost(path + '/image').timeoutOnce()
    mockAxios
      .onPost(path + '/image')
      .reply(200, { imagePng: 'iVBORw0KGgo=', prompt: 'A starry sky' })
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      mountHomeView()
      await flushPromises()
      expect(readChatTurn()).toMatchObject({
        id: pending.id,
        text: 'A starry sky',
      })
      expect(readChatTurn()).not.toHaveProperty('scene')
      await vi.advanceTimersByTimeAsync(5000)
      await flushPromises()
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      const posts = mockAxios.history.post.filter(({ url }) =>
        url?.startsWith(path),
      )
      expect(posts.map(({ url }) => url)).toEqual([
        path + '/scene-prompt',
        path + '/image',
        path + '/image',
      ])
      expect(posts[2].data).toBe(posts[1].data)
      expect(chat.messages).toHaveLength(2)
      expect(chat.messages.at(-1)?.imageDetails?.prompt).toBe('A starry sky')
    } finally {
      vi.useRealTimers()
    }
  })

  it('stops before image generation when a resumed scene has an empty caption', async () => {
    const pending = createImageTurn(serverId, {
      messages: [{ role: 'assistant', content: 'Over the hills' }],
      chatModelSystemMessage: null,
    })
    saveChatTurn(pending)
    mockAxios
      .onPost('/chat/turns/' + pending.id + '/scene-prompt')
      .reply(200, '  ')
    mountHomeView()
    await vi.waitFor(() => expect(readChatTurn()).toBeNull())
    expect(snackbarState.message).toContain('empty prompt')
    expect(
      mockAxios.history.post.some(({ url }) => url?.endsWith('/image')),
    ).toBe(false)
    expect(chat.requestPending).toBe(false)
    expect(chat.messages).toHaveLength(1)
  })

  it('ignores a late scene prompt when Draw Scene is cancelled', async () => {
    const pending = createImageTurn(serverId, {
      messages: [{ role: 'user', content: 'Look up' }],
      chatModelSystemMessage: 'At sea',
    })
    saveChatTurn(pending)
    const response = deferred<[number, string]>()
    const path = '/chat/turns/' + pending.id
    mockAxios.onPost(path + '/scene-prompt').reply(() => response.promise)
    const wrapper = mountHomeView()
    await flushPromises()
    expect(wrapper.get('#chat-messages').text()).toContain(
      'Writing an image prompt',
    )
    wrapper.getComponent(ChatMessages).vm.$emit('cancel-generation')
    response.resolve([200, 'The moon'])
    await flushPromises()
    expect(mockAxios.history.delete[0].url).toBe(path + '/generation')
    expect(
      mockAxios.history.post.some(({ url }) => url?.endsWith('/image')),
    ).toBe(false)
    expect(readChatTurn()).toBeNull()
    expect(chat.messages).toHaveLength(1)
  })

  it('sends only the image prompt and renders the PNG in the assistant bubble', async () => {
    const response = deferred<[number, { imagePng: string; prompt: string }]>()
    const fluxParams = {
      width: 640,
      height: 384,
      steps: 12,
      shift: 14.5,
      guidanceScale: 1,
      capacity: 32768,
      strength: 0.75,
      seed: 0,
    }
    mockAxios
      .onGet('/model-entries')
      .reply(200, [
        chatModel,
        { ...chatModel, id: 21, label: 'Klein', purpose: 'FLUX', fluxParams },
        { ...chatModel, id: 22, purpose: 'FLUX_ENCODER' },
        { ...chatModel, id: 23, purpose: 'FLUX_VAE' },
        { ...chatModel, id: 24, purpose: 'SCENE_PROMPT' },
        { ...chatModel, id: 25, purpose: 'FLUX_PUP' },
      ])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      fluxModelId: 21,
      fluxEncoderId: 22,
      fluxVaeId: 23,
      scenePromptModelId: 24,
      fluxPupId: 25,
    })
    mockAxios
      .onPost(/^\/chat\/turns\/[^/]+\/image$/)
      .reply(() => response.promise)
    const wrapper = mountHomeView()
    await flushPromises()
    const input = wrapper.getComponent(ChatInput)
    const [textTab, imageTab] = input.findAll('[role="tab"]')
    const field = input.get('input[type="text"]')
    expect(input.props('image')).toBe(false)
    await field.setValue('draft text')
    await imageTab.trigger('click')
    expect(input.find('input[type="file"]').exists()).toBe(true)
    expect(field.attributes('placeholder')).toContain('FLUX')
    await field.setValue('  a red apple  ')
    await field.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    const turn = readChatTurn()!
    expect(turn.image).toBe(true)
    const transcript = wrapper.get('#chat-messages')
    expect(transcript.find('.user').exists()).toBe(false)
    expect(transcript.findAll('.assistant')).toHaveLength(2)
    expect(transcript.get('.preview-text').text()).toBe('a red apple')
    expect(transcript.text()).toContain('Generating an image with FLUX')
    expect(chat.messages).toHaveLength(1)
    catalog.models.find(({ id }) => id === 21)!.fluxParams!.steps = 42
    expect(field.attributes('disabled')).toBeDefined()
    const request = mockAxios.history.post.find(({ url }) =>
      url?.endsWith('/image'),
    )!
    expect(request.url).toBe(`/chat/turns/${turn.id}/image`)
    expect(request.headers?.['X-Chat-Server']).toBe(serverId)
    expect(JSON.parse(request.data)).toEqual({ prompt: 'a red apple' })
    expect(input.find('.draw-scene').exists()).toBe(true)
    expect(
      mockAxios.history.post.some(({ url }) => url?.endsWith('/scene-prompt')),
    ).toBe(false)
    const png = 'iVBORw0KGgoAAAANSUhEUg=='
    response.resolve([
      200,
      { imagePng: png, prompt: 'a red apple in a basket' },
    ])
    await vi.waitFor(() => expect(readChatTurn()).toBeNull())
    expect(chatApi.completeChat).not.toHaveBeenCalled()
    expect(chatApi.encodeChatInput).not.toHaveBeenCalled()
    expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
    expect(chat.messages.at(-1)).toMatchObject({
      role: 'assistant',
      imagePng: png,
      imageDetails: {
        prompt: 'a red apple in a basket',
        originalPrompt: 'a red apple',
        modelId: 21,
        model: 'Klein',
        params: { steps: 12 },
      },
    })
    expect(chat.messages).toHaveLength(2)
    expect(transcript.text()).not.toContain('a red apple')
    expect(transcript.find('.user').exists()).toBe(false)
    expect(wrapper.get('.assistant .chat-bubble img').attributes('src')).toBe(
      `data:image/png;base64,${png}`,
    )
    expect(localStorage.getItem('spring-llamacpp-jni')).not.toContain(png)
    await transcript.get('.image-preview').trigger('click')
    const details = wrapper.getComponent(ChatImageDetails)
    expect(details.get('.prompt').text()).toBe('a red apple in a basket')
    expect(details.text()).toContain('Original prompt')
    expect(details.findAll('.prompt')[1].text()).toBe('a red apple')
    const download = transcript.get('a[download]')
    expect(download.text()).toBe('Download')
    expect(download.attributes('href')).toBe('data:image/png;base64,' + png)
    expect(download.attributes('download')).toMatch(/\.png$/u)
    expect(details.text()).toContain('640 × 384 px')
    expect(details.text()).toContain('FLUX.3 Image Klein')
    expect(details.findAll('dd').map((row) => row.text())).toEqual(
      expect.arrayContaining(['12', '14.5', '1', '0']),
    )
    expect(transcript.find('.image-bubble [contenteditable]').exists()).toBe(
      false,
    )
    await transcript.get('.image-bubble .float-right').trigger('click')
    expect(wrapper.findComponent(ChatImageDetails).exists()).toBe(false)
    await textTab.trigger('click')
    expect((field.element as HTMLInputElement).value).toBe('draft text')
    await field.setValue('Back to chat')
    await field.trigger('keydown', { key: 'Enter' })
    await vi.waitFor(() => expect(chatApi.completeChat).toHaveBeenCalledOnce())
    expect(
      vi.mocked(chatApi.completeChat).mock.calls[0][0].messages.slice(1),
    ).toEqual([
      { role: 'assistant', content: 'Hello World' },
      { role: 'user', content: 'Back to chat' },
    ])
  })

  it('recreates image inputs without submitting or replacing the text draft', async () => {
    const transformer: ModelEntry = {
      ...chatModel,
      id: 21,
      purpose: 'FLUX_3_KLEIN_BASE',
      label: 'Renamed',
      fluxParams: {
        width: 640,
        height: 384,
        steps: 20,
        shift: 12,
        guidanceScale: 4,
        capacity: 32768,
        strength: 0.75,
        seed: 1,
      },
    }
    mockAxios
      .onGet('/model-entries')
      .reply(200, [
        chatModel,
        transformer,
        { ...chatModel, id: 22, purpose: 'FLUX_ENCODER' },
        { ...chatModel, id: 23, purpose: 'FLUX_VAE' },
        { ...transformer, label: 'Original', id: 24 },
      ])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      fluxModelId: 24,
      fluxEncoderId: 22,
      fluxVaeId: 23,
    })
    const references = ['iVBORw0KGgo=', '/9j/AA==']
    chat.messages = [
      {
        id: 2,
        role: 'assistant',
        content: 'Generated image',
        imagePng: 'iVBORw0KGgo=',
        imageDetails: {
          prompt: 'Blue sky on a sunny day',
          originalPrompt: 'Blue sky',
          negativePrompt: 'clouds',
          modelId: 21,
          model: 'Original',
          purpose: transformer.purpose,
        },
        imageReferences: references,
      },
    ]
    const wrapper = mountHomeView(undefined, { teleport: true })
    await flushPromises()
    const input = wrapper.getComponent(ChatInput)
    const field = input.get('input[type="text"]')
    await field.setValue('Keep this draft')
    expect(wrapper.find('.image-actions').exists()).toBe(false)
    await wrapper.get('.image-preview').trigger('click')
    const [recreate, parameters] = wrapper.findAll('.image-actions button')
    expect(parameters.text()).toBe('Parameters')
    await parameters.trigger('click')
    await flushPromises()
    const dialog = wrapper.get('[role="dialog"]')
    expect(dialog.text()).toContain('Renamed')
    expect(dialog.text()).toContain('Diffusion steps')
    await dialog.get('.v-card-actions button').trigger('click')
    // A replacement with the same label must never inherit the old image's edit action.
    catalog.models = catalog.models.filter((entry) => entry.id !== 21)
    await flushPromises()
    expect(wrapper.get('.image-actions').text()).not.toContain('Parameters')
    expect(recreate.text()).toBe('Recreate')
    await recreate.trigger('click')
    await flushPromises()
    expect(input.props('image')).toBe(true)
    expect((field.element as HTMLInputElement).value).toBe('Blue sky')
    expect(
      input.get<HTMLInputElement>('.negative-prompt input').element.value,
    ).toBe('clouds')
    expect(
      input.findAll('.preview img').map((img) => img.attributes('src')),
    ).toEqual([
      `data:image/png;base64,${references[0]}`,
      `data:image/jpeg;base64,${references[1]}`,
    ])
    expect(wrapper.find('.image-details').exists()).toBe(false)
    expect(
      mockAxios.history.post.some(({ url }) => url?.endsWith('/image')),
    ).toBe(false)
    await input.findAll('[role="tab"]')[0].trigger('click')
    expect((field.element as HTMLInputElement).value).toBe('Keep this draft')
  })

  it('shows diffusion steps and reconnects to the same image turn after a timed-out check', async () => {
    const pending = createImageTurn(serverId, { prompt: 'sailboat' })
    saveChatTurn(pending)
    const path = `/chat/turns/${pending.id}/image`
    const progress = `${path}/progress`
    const original = deferred<[number, string]>()
    mockAxios.onPost(path).replyOnce(() => original.promise)
    mockAxios
      .onPost(path)
      .reply(200, { imagePng: 'iVBORw0KGgoAAAANSUhEUg==', prompt: 'sailboat' })
    mockAxios
      .onGet(progress)
      .replyOnce(200, { stage: 'DENOISING', step: 3, totalSteps: 12 })
    mockAxios.onGet(progress).timeoutOnce()
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      const wrapper = mountHomeView()
      await flushPromises()
      await vi.advanceTimersByTimeAsync(2000)
      await flushPromises()
      expect(wrapper.text()).toContain('3 of 12 steps complete')
      const poll = mockAxios.history.get.find(({ url }) => url === progress)!
      expect(poll.timeout).toBe(5000)
      expect(poll.headers?.['X-Chat-Server']).toBe(serverId)
      await vi.advanceTimersByTimeAsync(2000)
      await flushPromises()
      expect(wrapper.text()).toContain('Could not connect to the backend')
      expect(snackbarState.message).not.toBe('Did not receive response!')
      expect(readChatTurn()?.id).toBe(pending.id)
      expect(
        mockAxios.history.post.find(({ url }) => url === path)?.signal?.aborted,
      ).toBe(true)
      expect(mockAxios.history.delete).toHaveLength(0)
      await vi.advanceTimersByTimeAsync(5000)
      await flushPromises()
      await vi.waitFor(() => expect(readChatTurn()).toBeNull())
      expect(
        mockAxios.history.post.filter(({ url }) => url === path),
      ).toHaveLength(2)
      expect(wrapper.findAll('.image-bubble')).toHaveLength(1)
      await vi.advanceTimersByTimeAsync(4000)
      expect(
        mockAxios.history.get.filter(({ url }) => url === progress),
      ).toHaveLength(2)
    } finally {
      original.resolve([200, 'iVBORw0KGgo='])
      vi.useRealTimers()
    }
  })

  it('warns if the native stage stalls and stops checking a cancelled image turn', async () => {
    const pending = createImageTurn(serverId, { prompt: 'lake' })
    saveChatTurn(pending)
    const path = `/chat/turns/${pending.id}/image`
    const original = deferred<[number, string]>()
    mockAxios.onPost(path).reply(() => original.promise)
    mockAxios
      .onGet(`${path}/progress`)
      .reply(200, { stage: 'ENCODING', step: 0, totalSteps: 0 })
    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] })
    try {
      const wrapper = mountHomeView()
      await flushPromises()
      await vi.advanceTimersByTimeAsync(2000)
      expect(wrapper.text()).toContain('Encoding inputs')
      vi.setSystemTime(Date.now() + 60_000)
      await vi.advanceTimersByTimeAsync(2000)
      expect(wrapper.text()).toContain('No progress for over a minute')
      expect(readChatTurn()?.id).toBe(pending.id)
      wrapper.getComponent(ChatMessages).vm.$emit('cancel-generation')
      await flushPromises()
      await vi.advanceTimersByTimeAsync(6000)
      expect(
        mockAxios.history.get.filter(({ url }) => url === `${path}/progress`),
      ).toHaveLength(2)
      expect(mockAxios.history.delete[0].url).toBe(
        `/chat/turns/${pending.id}/generation`,
      )
      expect(readChatTurn()).toBeNull()
    } finally {
      original.resolve([200, 'iVBORw0KGgo='])
      vi.useRealTimers()
    }
  })

  it('resumes an image request with no registered chat model', async () => {
    const pending = createImageTurn(serverId, {
      prompt: 'sailboat',
      references: ['png1', 'png2'],
    })
    saveChatTurn(pending)
    mockAxios.onGet('/model-entries').reply(200, [])
    mockAxios
      .onGet('/model-entries/selection')
      .reply(200, { modelEntryId: null })
    mockAxios
      .onPost(`/chat/turns/${pending.id}/image`)
      .reply(200, { imagePng: 'iVBORw0KGgoAAAANSUhEUg==', prompt: 'sailboat' })
    const wrapper = mountHomeView()
    await vi.waitFor(() => expect(readChatTurn()).toBeNull())
    expect(
      JSON.parse(
        mockAxios.history.post.find((r) => r.url?.endsWith('/image'))!.data,
      ),
    ).toEqual({ prompt: 'sailboat', references: ['png1', 'png2'] })
    expect(wrapper.getComponent(ChatInput).props('image')).toBe(false)
    expect(
      wrapper
        .getComponent(ChatInput)
        .get('input[type="text"]')
        .attributes('disabled'),
    ).toBeDefined()
    expect(chat.messages.at(-1)).toMatchObject({
      id: `${pending.id}:assistant`,
      imagePng: 'iVBORw0KGgoAAAANSUhEUg==',
      imageDetails: { prompt: 'sailboat' },
      imageReferences: ['png1', 'png2'],
    })
    expect(localStorage.getItem('spring-llamacpp-jni')).not.toContain('png1')
    await wrapper.get('.image-preview').trigger('click')
    const details = wrapper.getComponent(ChatImageDetails)
    expect(
      details.findAll('img').map((image) => image.attributes('src')),
    ).toEqual(['data:image/jpeg;base64,png1', 'data:image/jpeg;base64,png2'])
    mockAxios
      .onPost('/chat-states')
      .reply(200, { id: 42, timestamp: '2026-07-01' })
    wrapper.getComponent(ApplicationSettings).vm.$emit('save-state')
    await flushPromises()
    const saved = JSON.parse(
      mockAxios.history.post.find(({ url }) => url === '/chat-states')!.data,
    )
    expect(saved.messages.at(-1)).toMatchObject({
      imageDetails: { prompt: 'sailboat' },
      imageReferences: ['png1', 'png2'],
      imagePng: 'iVBORw0KGgoAAAANSUhEUg==',
    })
    await wrapper.get('.image-bubble .float-left').trigger('click')
    await vi.waitFor(() => expect(chat.messages).toHaveLength(1))
    expect(wrapper.find('.image-preview').exists()).toBe(false)
    expect(chatApi.completeChat).not.toHaveBeenCalled()
  })

  it('triggers send message flow when ChatInput emits send-message', async () => {
    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    const chatInput = homeView.findComponent(ChatInput)

    await flushPromises()
    await chatInput.vm.$emit('send-message', 'Hello AI')
    await flushPromises()

    expect(chat.messages).toContainEqual({
      role: 'user',
      id: expect.stringMatching(/:user$/),
      content: 'Hello AI',
    })
    expect(chatApi.completeChat).toHaveBeenCalled()
  })

  it('loads the chat model before posting when the selection points to Parler', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onPost('/model-entries/10/load').reply(204)
    const wrapper = mountHomeView()
    try {
      await flushPromises()
      catalog.selectedModelId = ttsModel.id
      const input = wrapper.getComponent(ChatInput)
      await input.get('input').setValue('Send this to chat')
      await input.get('input').trigger('keydown', { key: 'Enter' })
      await flushPromises()

      const posts = mockAxios.history.post.filter(
        ({ url }) =>
          url?.endsWith('/load') ||
          turnRequest(url).operation === '/chat/completions',
      )
      expect(posts.map(({ url }) => turnRequest(url).operation ?? url)).toEqual(
        ['/model-entries/10/load', '/chat/completions'],
      )
      expect(JSON.parse(posts[1].data).modelEntryId).toBe(chatModel.id)
      expect(catalog.selectedModelId).toBe(chatModel.id)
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
      catalog.selectedModelId = ttsModel.id
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Keep this message')
      await flushPromises()

      expect(chatApi.completeChat).not.toHaveBeenCalled()
      expect(chat.messages.at(-1)?.content).toBe('Keep this message')
      expect(snackbarState.message).toBe('Chat model is unavailable')
    } finally {
      wrapper.unmount()
    }
  })

  it('saves the system message and scratchpad on change without a confirmation snackbar', async () => {
    const defaultsUrl = '/model-entries/10/chat-params'
    mockAxios.onPatch(defaultsUrl).reply(200, settings)
    const wrapper = mountHomeView()
    try {
      await flushPromises()
      const controls = wrapper.getComponent(ChatSettings)
      const fields = controls.findAll('textarea:not([readonly])')
      expect(fields).toHaveLength(2)
      const [prompt, scratchPad] = fields

      prompt.element.value = 'Use this system prompt'
      await prompt.trigger('input')
      expect(mockAxios.history.patch).toHaveLength(0)
      await prompt.trigger('change')
      await flushPromises()
      expect(mockAxios.history.patch).toHaveLength(1)
      expect(mockAxios.history.patch[0].headers?.['Content-Type']).toBe(
        'application/json-patch+json',
      )
      expect(JSON.parse(mockAxios.history.patch[0].data)).toEqual([
        {
          op: 'replace',
          path: '/systemMessage',
          value: 'Use this system prompt',
        },
      ])

      scratchPad.element.value = 'Notes for this model'
      await scratchPad.trigger('input')
      expect(mockAxios.history.patch).toHaveLength(1)
      await scratchPad.trigger('change')
      await flushPromises()
      expect(mockAxios.history.patch).toHaveLength(2)
      expect(JSON.parse(mockAxios.history.patch[1].data)).toEqual([
        { op: 'replace', path: '/scratchPad', value: 'Notes for this model' },
      ])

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
    mockAxios.onPatch(defaultsUrl).replyOnce(async (request) => {
      await firstSave
      savedSettings = { ...savedSettings, ...patchedFields(request.data) }
      return [200, savedSettings]
    })
    mockAxios.onPatch(defaultsUrl).reply((request) => {
      savedSettings = { ...savedSettings, ...patchedFields(request.data) }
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
        temperature: 0.6,
      })
      await flushPromises()
      void saveModelParams(chatModel.id, {
        temperature: 0.5,
        maxTokens: 321,
      })
      await updateText({ systemMessage: 'New first prompt' })
      await updateText({ scratchPad: 'New first notes' })
      expect(mockAxios.history.patch).toHaveLength(1)

      await picker.vm.$emit('model-selected', otherModel.id)
      await flushPromises()
      expect(catalog.selectedModelId).toBe(otherModel.id)
      expect(catalog.modelSettings.temperature).toBe(0.75)
      expect(catalog.modelSettings.systemMessage).toBe('Other prompt')
      expect(catalog.modelSettings.scratchPad).toBe('Other notes')
      expect(mockAxios.history.patch).toHaveLength(1)

      await picker.vm.$emit('model-selected', chatModel.id)
      await flushPromises()
      expect(catalog.selectedModelId).toBe(otherModel.id)
      expect(
        mockAxios.history.get.filter(({ url }) => url === defaultsUrl),
      ).toHaveLength(1)

      releaseFirstSave()
      await vi.waitFor(() => expect(catalog.selectedModelId).toBe(chatModel.id))
      expect(mockAxios.history.patch.map(({ url }) => url)).toEqual([
        defaultsUrl,
        defaultsUrl,
      ])
      expect(savedSettings).toMatchObject({
        temperature: 0.5,
        maxTokens: 321,
        systemMessage: 'New first prompt',
        scratchPad: 'New first notes',
      })
      expect(catalog.modelSettings.systemMessage).toBe('New first prompt')
      expect(catalog.modelSettings.scratchPad).toBe('New first notes')
      expect(catalog.modelSettings.temperature).toBe(0.5)
      expect(catalog.modelSettings.maxTokens).toBe(321)
    } finally {
      releaseFirstSave()
      wrapper.unmount()
    }
  })

  it('shows the sentence average when editing a reply without Chat Flow or speech', async () => {
    const reply = 'First sentence. Second sentence.'
    mockAxios.onGet('/model-entries').reply(200, [chatModel, bertModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      bertModelId: bertModel.id,
      encoderScope: 'PER_SENTENCE',
    })
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
    mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(
      200,
      JSON.stringify({
        result: { embeddings: [[0.25]], n_tokens: 1, n_embd: 1 },
      }),
    )
    mockAxios
      .onPost(inferenceRoute('/chat/classifier'))
      .replyOnce(200, JSON.stringify({ joy: 60 }))
      .onPost(inferenceRoute('/chat/classifier'))
      .replyOnce(200, JSON.stringify({ joy: 20 }))
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper
      .getComponent(ChatInput)
      .vm.$emit('send-message', 'A plain text response')
    await vi.waitFor(() => expect(chat.requestPending).toBe(false))

    expect(
      vi
        .mocked(chatApi.encodeChatInput)
        .mock.calls.map(([request]) => request.messages[0].content),
    ).toEqual(['First sentence.', 'Second sentence.'])
    const assistant = chat.messages.at(-1)
    expect(assistant?.sentenceEmotions).toHaveLength(2)
    expect(assistant?.emotion).toEqual({ joy: 40 })
    const transcript = wrapper.getComponent(ChatMessages)
    await transcript.vm.$emit('edit-message', assistant!.id!)
    expect(transcript.findAllComponents(GoEmotionClassifier)).toHaveLength(1)
    expect(
      transcript.getComponent(GoEmotionClassifier).props('emotion'),
    ).toEqual({ joy: 40 })
    expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
  })

  it('creates and replaces audio on an edited user bubble without running a chat turn', async () => {
    const cache = vi.spyOn(messageMedia, 'cacheMessageMedia')
    const voice = {
      ...alternateTtsModel,
      purpose: 'QWEN3_TTS',
      ttsParams: { ...DEFAULT_TTS_PARAMS, streamGeneration: true },
    }
    mockAxios.onGet('/model-entries').reply(200, [voice])
    mockAxios
      .onGet('/model-entries/selection')
      .reply(200, { modelEntryId: null })
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: voice.id,
      qwen3TtsProjectorId: 306,
    })
    mockAxios
      .onPost(inferenceRoute('/chat/tts/stream'))
      .replyOnce(200, 'UklGRg==')
    mockAxios.onPost(inferenceRoute('/chat/tts/stream')).replyOnce(200, 'AQI=')
    chat.messages = [{ id: 0, role: 'user', content: 'First text' }]
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper.get('.user [aria-label="Create audio"]').trigger('click')
    await flushPromises()
    expect(chat.messages[0].audio).toEqual(['data:audio/wav;base64,UklGRg=='])
    chat.updateMessage(0, 'Updated text')
    await wrapper.get('.user [aria-label="Recreate audio"]').trigger('click')
    await flushPromises()
    expect(chat.messages).toEqual([
      {
        id: 0,
        role: 'user',
        content: 'Updated text',
        audio: ['data:audio/wav;base64,AQI='],
      },
    ])
    const streams = mockAxios.history.post.filter(({ url }) =>
      url?.endsWith('/speech-stream'),
    )
    expect(streams).toHaveLength(2)
    expect(streams[0].url).not.toBe(streams[1].url)
    expect(cache).toHaveBeenLastCalledWith(0, ['data:audio/wav;base64,AQI='])
    expect(JSON.parse(streams[1].data)).toMatchObject({
      modelEntryId: voice.id,
      clips: [{ text: 'Updated text' }],
    })
    expect(chatApi.completeChat).not.toHaveBeenCalled()
    expect(readChatTurn()).toBeNull()
    expect(chat.requestPending).toBe(false)
    expect(mockAxios.history.get.some(({ url }) => url === '/chat-flow')).toBe(
      false,
    )
    expect(mockAxios.history.delete).toHaveLength(2)
  })

  it('uses the current speech slot for an existing reply and preserves its summary and emotion', async () => {
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, ttsModel, alternateTtsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: alternateTtsModel.id,
    })
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
    chat.messages = [
      { id: 8, role: 'assistant', content: 'Hello.', emotion: { joy: 75 } },
    ]
    chat.summaries = [{ id: 'summary', content: 'Greeting', messageIds: [8] }]
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper.get('.assistant [aria-label="Create audio"]').trigger('click')
    await vi.waitFor(() => expect(chat.messages[0].audio).toHaveLength(1))
    expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledWith(
      expect.objectContaining({ modelEntryId: alternateTtsModel.id }),
      expect.objectContaining({ index: 0 }),
      undefined,
    )
    expect(chat.messages[0].emotion).toEqual({ joy: 75 })
    expect(chat.summaries[0].messageIds).toEqual([8])
    expect(chatApi.completeChat).not.toHaveBeenCalled()
    expect(catalog.selectedModelId).toBe(chatModel.id)
  })

  it('previews sentence progress on a single bubble while regenerating audio', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
      ttsScope: 'PER_SENTENCE',
    })
    const pending = deferred<string>()
    vi.mocked(chatApi.synthesizeSpeechClip)
      .mockResolvedValueOnce('AQI=')
      .mockReturnValueOnce(pending.promise)
    chat.messages = [
      {
        id: 8,
        role: 'assistant',
        content: 'Good morning. Good evening.',
        audio: ['old'],
      },
    ]
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper.get('[aria-label="Recreate audio"]').trigger('click')
    await flushPromises()
    const bubble = wrapper.get('.assistant .chat-bubble')
    expect(bubble.get('[role="status"]').text()).toBe('Generating speech…')
    expect(bubble.get('.preview-text strong').text()).toBe('Good morning.')
    expect(bubble.get('.preview-text').text()).toContain('Good evening.')
    pending.resolve('AQI=')
    await vi.waitFor(() => expect(chat.requestPending).toBe(false))
    expect(bubble.find('.preview-text').exists()).toBe(false)
    expect(chat.messages).toHaveLength(1)
  })

  it('keeps the previous recording if regeneration fails or is canceled', async () => {
    const original = ['data:audio/wav;base64,AA==']
    chat.messages = [
      { id: 1, role: 'assistant', content: 'Hello.', audio: original },
    ]
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
    })
    const pending = deferred<string>()
    vi.mocked(chatApi.synthesizeSpeechClip)
      .mockRejectedValueOnce(new Error('Speech failed'))
      .mockReturnValueOnce(pending.promise)
    const wrapper = mountHomeView()
    await flushPromises()
    const button = () => wrapper.get('[aria-label="Recreate audio"]')
    await button().trigger('click')
    await flushPromises()
    expect(chat.messages[0].audio).toEqual(original)
    expect(chat.requestPending).toBe(false)
    await button().trigger('click')
    await flushPromises()
    expect(readChatTurn()).toBeNull()
    await wrapper.get('[aria-label="Stop audio generation"]').trigger('click')
    pending.resolve('AQI=')
    await flushPromises()
    expect(chat.messages[0].audio).toEqual(original)
    expect(chat.requestPending).toBe(false)
    expect(mockAxios.history.delete.at(-1)?.url).toMatch(/\/generation$/u)
  })

  it('explains missing speech configuration without generating another reply', async () => {
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper.get('[aria-label="Create audio"]').trigger('click')
    await flushPromises()
    expect(snackbarState.message).toContain('Feature Slots')
    expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
    expect(chatApi.completeChat).not.toHaveBeenCalled()
    expect(chat.requestPending).toBe(false)
  })

  it('speaks Pocket text unchanged at 24 kHz and skips Parler descriptions even with T5 selected', async () => {
    const pocket = {
      ...alternateTtsModel,
      label: 'Pocket',
      purpose: 'POCKET_TTS',
    }
    const reply = "It's 2026, isn't it?"
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, t5Model, ttsModel, pocket])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      t5ModelId: t5Model.id,
      ttsModelId: pocket.id,
      pocketTtsProjectorId: 306,
      loadOrder: 'CONCURRENT',
    })
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
    const wrapper = mountHomeView()
    await flushPromises()
    await wrapper.getComponent(ChatInput).vm.$emit('send-message', 'Speak')
    await vi.waitFor(() => expect(chat.messages.at(-1)?.audio).toHaveLength(1))
    expect(chatApi.synthesizeSpeechClip.mock.calls[0][0]).toMatchObject({
      modelEntryId: pocket.id,
      messages: [{ role: 'user', content: reply }],
      speechModels: { ttsModelId: pocket.id, t5ModelId: null },
    })
    expect(chatApi.encodeChatInput).not.toHaveBeenCalled()
    expect(
      mockAxios.history.get.some(({ url }) =>
        url?.endsWith('/tts-description-rules'),
      ),
    ).toBe(false)
    const data = chat.messages.at(-1)!.audio![0].split(',')[1]
    const wav = Uint8Array.from(atob(data), (c) => c.charCodeAt(0))
    expect(new DataView(wav.buffer).getUint32(24, true)).toBe(24_000)
  })

  it.each([
    ['CONCURRENT', 51],
    ['SEQUENTIAL', 51],
    ['CONCURRENT', null],
  ] as const)(
    'keeps GoEmotion independent of projected speech for %s with projector %s',
    async (loadOrder, projectorId) => {
      const decoder = { ...alternateTtsModel, purpose: 'QWEN3_TTS' }
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, bertModel, t5Model, decoder])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...fullFeatureSlots,
        ttsModelId: decoder.id,
        qwen3TtsProjectorId: projectorId,
        loadOrder,
      })
      mockAxios
        .onPost(inferenceRoute('/chat/completions'))
        .reply(200, 'Good morning.')
      vi.mocked(chatApi.encodeChatInput).mockResolvedValue({
        embeddings: [[1]],
        n_tokens: 1,
        n_embd: 1,
      })
      vi.mocked(chatApi.classifyEmotion).mockResolvedValue({ joy: 50 })
      mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper.getComponent(ChatInput).vm.$emit('send-message', 'Speak')
      await vi.waitFor(() => expect(chat.requestPending).toBe(false))
      const calls = vi.mocked(chatApi.encodeChatInput).mock.calls
      expect(calls).toHaveLength(1)
      expect(calls[0][0].modelEntryId).toBe(bertModel.id)
      const companions =
        loadOrder === 'CONCURRENT' && projectorId != null
          ? {
              bertModelId: bertModel.id,
              ttsModelId: decoder.id,
              t5ModelId: null,
            }
          : undefined
      expect(calls[0][0].speechModels).toEqual(companions)
      expect(chat.messages.at(-1)?.emotion).toEqual({ joy: 50 })
      if (projectorId == null) {
        expect(chatApi.synthesizeSpeechClip).not.toHaveBeenCalled()
        return
      }
      const clip = vi.mocked(chatApi.synthesizeSpeechClip).mock.calls[0][0]
      expect(clip.speechModels).toEqual(companions)
      expect(clip.embeddings).toBeUndefined()
    },
  )

  it('uses the profile of the Parler model selected in Feature Slots', async () => {
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, ttsModel, alternateTtsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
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
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')

    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView
      .findComponent(ChatInput)
      .vm.$emit('send-message', 'A plain text response')
    await flushPromises()

    const completionRequest = chatApi.completeChat.mock.calls[0][0]
    const ttsRequest = chatApi.synthesizeSpeechClip.mock.calls[0][0]
    expect(ttsRequest).toMatchObject({
      chatParams: speechParams,
      modelEntryId: alternateTtsModel.id,
    })
    expect(completionRequest).toMatchObject({
      modelEntryId: chatModel.id,
      chatParams: {
        contextSize: catalog.modelSettings.contextSize,
        temperature: catalog.modelSettings.temperature,
        maxTokens: catalog.modelSettings.maxTokens,
      },
    })
    expect(
      mockAxios.history.get.some(
        ({ url }) => url === `/model-entries/${ttsModel.id}/chat-params`,
      ),
    ).toBe(false)
  })

  it('uses BERT embeddings for emotion classification and T5 embeddings for TTS', async () => {
    mockAxios
      .onPost(inferenceRoute('/chat/completions'))
      .reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, bertModel, t5Model, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, fullFeatureSlots)
    const bertParams = { contextSize: 512, batchSize: 256, uBatchSize: 64 }
    const t5Params = { contextSize: 256, batchSize: 128, uBatchSize: 32 }
    mockAxios
      .onGet(`/model-entries/${bertModel.id}/chat-params`)
      .reply(200, { ...settings, ...bertParams })
    mockAxios
      .onGet(`/model-entries/${t5Model.id}/chat-params`)
      .reply(200, { ...settings, ...t5Params })
    mockAxios
      .onGet(`/model-entries/${ttsModel.id}/tts-description-rules`)
      .reply(200, {
        rules: [
          {
            description: 'Elisabeth speaks in an angry animated tone.',
            emotions: [
              {
                category: 'desire',
                operator: 'GT',
                threshold: 20,
                join: 'AND',
              },
              { category: 'anger', operator: 'GT', threshold: 20, join: 'AND' },
              { category: 'fear', operator: 'GT', threshold: 40, join: 'OR' },
            ],
          },
          {
            description: 'Thomas speaks at a steady pace.',
            emotions: [
              { category: 'fear', operator: 'GTE', threshold: 40, join: 'AND' },
            ],
          },
        ],
      })
    mockAxios.onPost(inferenceRoute('/chat/encoder')).replyOnce(
      200,
      JSON.stringify({
        result: {
          n_tokens: 1,
          n_embd: 2,
          embeddings: [[0.25, 0.75]],
        },
      }),
    )
    mockAxios.onPost(inferenceRoute('/chat/encoder')).replyOnce(
      200,
      JSON.stringify({
        result: { n_tokens: 1, n_embd: 2, embeddings: [[0.5, 0.5]] },
      }),
    )
    const classifier = { desire: 10, anger: 15, fear: 42.5 }
    mockAxios
      .onPost(inferenceRoute('/chat/classifier'))
      .reply(200, JSON.stringify(classifier))
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')

    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView.findComponent(ChatInput).vm.$emit('send-message', 'Hello AI')
    await flushPromises()
    expect(chatApi.encodeChatInput).toHaveBeenCalledTimes(2)
    expect(chatApi.encodeChatInput.mock.calls[0][0]).toMatchObject({
      chatParams: bertParams,
      modelEntryId: bertModel.id,
    })
    expect(chatApi.encodeChatInput.mock.calls[1][0]).toMatchObject({
      chatParams: t5Params,
      modelEntryId: t5Model.id,
    })
    expect(chatApi.encodeChatInput.mock.calls[1][0].messages[0].content).toBe(
      'Elisabeth speaks in an angry animated tone.',
    )
    expect(chatApi.classifyEmotion).toHaveBeenCalledWith(
      { embeddings: [[0.25, 0.75]] },
      expect.objectContaining({ id: expect.any(String) }),
    )
    expect(chatApi.synthesizeSpeechClip).toHaveBeenCalled()
    const ttsRequest = chatApi.synthesizeSpeechClip.mock.calls[0][0]
    expect(ttsRequest.modelEntryId).toBe(ttsModel.id)
    expect(catalog.selectedModelId).toBe(chatModel.id)
    expect(ttsRequest.embeddings).toEqual([[0.5, 0.5]])
    expect(ttsRequest.chatParams.maxTokens).toBe(
      catalog.modelSettings.maxTokens,
    )
    expect(ttsRequest.chatParams.batchSize).toBe(
      catalog.modelSettings.batchSize,
    )
    expect(ttsRequest.chatParams.uBatchSize).toBe(
      catalog.modelSettings.uBatchSize,
    )
    const encoderRequests = mockAxios.history.post.filter(
      (request) => turnRequest(request.url).operation === '/chat/encoder',
    )
    expect(encoderRequests).toHaveLength(2)
    const classifierRequest = mockAxios.history.post.find(
      (request) => turnRequest(request.url).operation === '/chat/classifier',
    )
    expect(JSON.parse(classifierRequest?.data ?? '{}')).toEqual({
      embeddings: [[0.25, 0.75]],
    })
  })

  // Routing on an exact value distinguishes a sentence average from any one classification.
  function routeOnAnger(targetModelId: number, threshold: number) {
    mockAxios.onGet('/chat-flow').reply(200, {
      rules: [
        {
          id: 1,
          previousModels: [],
          emotions: [
            { category: 'anger', operator: 'EQ', threshold, join: 'AND' },
          ],
          targetModelId,
        },
      ],
    })
    mockAxios
      .onGet(`/model-entries/${targetModelId}/chat-params`)
      .reply(200, settings)
    mockAxios.onPost(`/model-entries/${targetModelId}/load`).reply(204)
  }

  it.each([true, false])(
    'uses only scored sentences with the fallback Chat Flow encoder (scores available: %s)',
    async (hasScores) => {
      const second = { ...chatModel, id: 30 }
      const sentences = [
        'First sentence.',
        'Skipped sentence.',
        'Last sentence.',
      ]
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, second, bertModel])
      mockAxios
        .onGet('/feature-slots')
        .reply(200, { ...disabledSpeech, encoderScope: 'PER_SENTENCE' })
      routeOnAnger(second.id, 16)
      mockAxios
        .onPost(inferenceRoute('/chat/completions'))
        .reply(200, sentences.join(' '))
      vi.mocked(chatApi.encodeChatInput).mockResolvedValue({
        embeddings: [[1]],
        n_tokens: 1,
        n_embd: 1,
      })
      vi.mocked(chatApi.classifyEmotion)
        .mockResolvedValueOnce(hasScores ? { anger: 12 } : {})
        .mockRejectedValueOnce(new Error('Could not score this sentence'))
        .mockResolvedValueOnce(hasScores ? { anger: 20 } : {})

      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Route this reply')
      await vi.waitFor(() => expect(chat.requestPending).toBe(false))

      const calls = vi.mocked(chatApi.encodeChatInput).mock.calls
      expect(calls.map(([request]) => request.messages[0].content)).toEqual(
        sentences,
      )
      const assistant = chat.messages.at(-1)
      expect(assistant?.emotion).toEqual(hasScores ? { anger: 16 } : undefined)
      expect(assistant?.sentenceEmotions?.length ?? 0).toBe(hasScores ? 2 : 0)
      expect(catalog.selectedModelId).toBe(hasScores ? second.id : chatModel.id)
    },
  )

  it.each([
    { encoderScope: 'PER_SENTENCE', ttsScope: 'PER_SENTENCE' },
    { encoderScope: 'PER_SENTENCE', ttsScope: 'PER_RESPONSE' },
    { encoderScope: 'PER_RESPONSE', ttsScope: 'PER_SENTENCE' },
    { encoderScope: 'PER_RESPONSE', ttsScope: 'PER_RESPONSE' },
  ] as const)(
    'routes on the editor scores for GoEmotion $encoderScope and speech $ttsScope',
    async ({ encoderScope, ttsScope }) => {
      const sentenceEmotion = encoderScope === 'PER_SENTENCE'
      const sentenceSpeech = ttsScope === 'PER_SENTENCE'
      const sentences = [
        'This is great!',
        'Please leave.',
        'Wonderful news!',
        'This is great!',
      ]
      const reply = sentences.join(' ')
      const secondChat: ModelEntry = {
        ...chatModel,
        id: 30,
        label: 'Second chat model',
      }
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, secondChat, bertModel, t5Model, ttsModel])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...fullFeatureSlots,
        encoderScope,
        ttsScope,
        loadOrder: sentenceSpeech ? 'ENCODERS_FIRST' : 'CONCURRENT',
      })
      routeOnAnger(secondChat.id, sentenceEmotion ? 16 : 99)
      mockAxios
        .onGet(`/model-entries/${ttsModel.id}/tts-description-rules`)
        .reply(200, {
          rules: [
            {
              description: 'A balanced voice.',
              emotions: [
                {
                  category: 'joy',
                  operator: 'EQ',
                  threshold: 38.5,
                  join: 'AND',
                },
                {
                  category: 'anger',
                  operator: 'EQ',
                  threshold: 16,
                  join: 'AND',
                },
              ],
            },
            {
              description: 'An excited voice.',
              emotions: [
                { category: 'joy', operator: 'GT', threshold: 40, join: 'AND' },
              ],
            },
            {
              description: 'A serious voice.',
              emotions: [
                {
                  category: 'anger',
                  operator: 'GT',
                  threshold: 40,
                  join: 'AND',
                },
              ],
            },
          ],
        })
      mockAxios.onPost(inferenceRoute('/chat/completions')).reply(200, reply)
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(({ data }) => {
        const { messages } = JSON.parse(data)
        const scoreOrEmbedding = new Map([
          [reply, 99],
          [sentences[0], 55],
          [sentences[1], 64],
          [sentences[2], 44],
          ['An excited voice.', 1],
          ['A serious voice.', 2],
          ['A balanced voice.', 3],
        ]).get(messages[0].content)
        return [
          200,
          JSON.stringify({
            result: {
              embeddings: [[scoreOrEmbedding]],
              n_tokens: 1,
              n_embd: 1,
            },
          }),
        ]
      })
      mockAxios.onPost(inferenceRoute('/chat/classifier')).reply(({ data }) => {
        const {
          embeddings: [[score]],
        } = JSON.parse(data)
        return [
          200,
          JSON.stringify(
            score === 99 || score === 64 ? { anger: score } : { joy: score },
          ),
        ]
      })
      mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')

      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      await vi.waitFor(() => expect(chat.requestPending).toBe(false))

      const classifiers = vi.mocked(chatApi.classifyEmotion).mock.calls
      expect(classifiers.map(([, step]) => step?.index)).toEqual(
        sentenceEmotion ? [0, 2, 4] : [0],
      )
      const encoderCalls = vi.mocked(chatApi.encodeChatInput).mock.calls
      expect(
        encoderCalls.map(([request]) => request.messages[0].content),
      ).toEqual([
        ...(sentenceEmotion ? new Set(sentences) : [reply]),
        ...(sentenceEmotion && sentenceSpeech
          ? ['An excited voice.', 'A serious voice.']
          : [sentenceEmotion ? 'A balanced voice.' : 'A serious voice.']),
      ])
      expect(encoderCalls[0][0].speechModels).toEqual({
        bertModelId: bertModel.id,
        t5ModelId: t5Model.id,
        ttsModelId: sentenceSpeech ? null : ttsModel.id,
      })
      const ttsCalls = vi.mocked(chatApi.synthesizeSpeechClip).mock.calls
      expect(ttsCalls.map(([request]) => request.messages[0].content)).toEqual(
        sentenceSpeech
          ? [
              'this is great.',
              'please leave.',
              'wonderful news.',
              'this is great.',
            ]
          : ['this is great. please leave. wonderful news. this is great.'],
      )
      expect(ttsCalls.map(([request]) => request.embeddings)).toEqual(
        sentenceSpeech
          ? sentenceEmotion
            ? [[[1]], [[2]], [[1]], [[1]]]
            : [[[2]], [[2]], [[2]], [[2]]]
          : [[[sentenceEmotion ? 3 : 2]]],
      )
      expect(ttsCalls[0][0].speechModels).toEqual(
        sentenceSpeech ? undefined : encoderCalls[0][0].speechModels,
      )
      expect(catalog.selectedModelId).toBe(secondChat.id)
      const assistant = chat.messages.at(-1)
      expect(assistant?.emotion).toEqual(
        sentenceEmotion ? { joy: 38.5, anger: 16 } : { anger: 99 },
      )
      expect(
        assistant?.sentenceEmotions?.map(({ start, end, scores }) => [
          reply.slice(start, end),
          scores,
        ]),
      ).toEqual(
        sentenceEmotion
          ? [
              [sentences[0], { joy: 55 }],
              [sentences[1], { anger: 64 }],
              [sentences[2], { joy: 44 }],
              [sentences[3], { joy: 55 }],
            ]
          : undefined,
      )
      expect(assistant?.audio).toHaveLength(
        sentenceSpeech ? sentences.length : 1,
      )
      for (const track of assistant?.audio as string[]) {
        expect(atob(track.split(',')[1]).slice(44)).toBe('\x01\x02')
      }
    },
  )

  it('continues with built-in speech conditioning when the BERT encoder returns a 400', async () => {
    mockAxios
      .onPost(inferenceRoute('/chat/completions'))
      .reply(200, 'Mocked response')
    mockAxios.onPost('/chat/token-count').reply(200, 5)
    mockAxios
      .onPost(inferenceRoute('/chat/encoder'))
      .replyOnce(
        400,
        JSON.stringify({ message: 'GoEmotion metadata was not found' }),
      )
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
    mockAxios
      .onGet('/model-entries')
      .reply(200, [chatModel, bertModel, t5Model, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, fullFeatureSlots)

    const wrapper = mountHomeView()
    const homeView = wrapper.findComponent(HomeView)
    await flushPromises()
    await homeView.findComponent(ChatInput).vm.$emit('send-message', 'Hello AI')
    await flushPromises()
    await vi.waitFor(() => {
      expect(chat.messages).toContainEqual(
        expect.objectContaining({
          role: 'assistant',
          content: 'Mocked response',
        }),
      )
      expect(snackbarState.message).toContain(
        'GoEmotion metadata was not found',
      )
    })

    expect(chatApi.encodeChatInput).toHaveBeenCalledTimes(1)
    expect(chatApi.classifyEmotion).not.toHaveBeenCalled()
    expect(chatApi.synthesizeSpeechClip).toHaveBeenCalled()
    expect(
      chatApi.synthesizeSpeechClip.mock.calls[0][0].embeddings,
    ).toBeUndefined()
    expect(snackbarState.color).toBe('warning')
  })

  it.each([false, true])(
    'quietly skips T5 when speech rules are absent or unmatched (configured: %s)',
    async (hasRules) => {
      mockAxios
        .onGet('/model-entries')
        .reply(200, [chatModel, bertModel, t5Model, ttsModel])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...fullFeatureSlots,
        encoderScope: hasRules ? 'PER_RESPONSE' : 'PER_SENTENCE',
        ttsScope: 'PER_RESPONSE',
      })
      mockAxios
        .onPost(inferenceRoute('/chat/completions'))
        .reply(200, 'One reply. Two sentences.')
      if (!hasRules)
        mockAxios
          .onGet(`/model-entries/${ttsModel.id}/tts-description-rules`)
          .reply(200, { rules: [] })
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(
        200,
        JSON.stringify({
          result: { n_tokens: 1, n_embd: 2, embeddings: [[0.25, 0.75]] },
        }),
      )
      mockAxios
        .onPost(inferenceRoute('/chat/classifier'))
        .reply(200, JSON.stringify({ joy: 0, anger: 25 }))
      mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')

      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Read this aloud')
      await vi.waitFor(() => expect(chat.requestPending).toBe(false))

      expect(
        vi
          .mocked(chatApi.encodeChatInput)
          .mock.calls.map(([request]) => request.modelEntryId),
      ).toEqual(hasRules ? [bertModel.id] : [bertModel.id, bertModel.id])
      expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledOnce()
      expect(
        vi.mocked(chatApi.synthesizeSpeechClip).mock.calls[0][0].embeddings,
      ).toBeUndefined()
      expect(snackbarState.show).toBe(false)
    },
  )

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
      catalog.models = [chatModel, secondChat]
      await flushPromises()
      expect(wrapper.findComponent(ChatFlowDialog).exists()).toBe(false)
      catalog.models = [chatModel, bertModel]
      await flushPromises()
      expect(wrapper.findComponent(ChatFlowDialog).exists()).toBe(false)
      catalog.models = [chatModel, secondChat, bertModel]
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
      const rule: ChatFlowRuleSettings = {
        id: 1,
        previousModels: [chatModel.id],
        emotions: [
          { category: 'anger', operator: 'GT', threshold: 30, join: 'AND' },
        ],
        targetModelId: secondChat.id,
      }
      const entries = [chatModel, secondChat, bertModel]
      if (ttsStatus !== null) {
        entries.push(ttsModel)
        mockAxios.onGet('/feature-slots').reply(200, {
          ...disabledSpeech,
          bertModelId: bertModel.id,
          ttsModelId: ttsModel.id,
        })
        mockAxios
          .onPost(inferenceRoute('/chat/tts'))
          .reply(
            ttsStatus,
            ttsStatus === 200
              ? 'AQI='
              : { message: 'Speech generation failed' },
          )
      }
      mockAxios.onGet('/model-entries').reply(200, entries)
      mockAxios.onGet('/chat-flow').reply(200, { rules: [rule] })
      mockAxios
        .onGet('/model-entries/30/chat-params')
        .reply(200, { ...settings, temperature: 0.45 })
      let finishSwitch!: () => void
      const switchingModel = new Promise<void>((resolve) => {
        finishSwitch = resolve
      })
      mockAxios.onPost('/model-entries/30/load').reply(async () => {
        await switchingModel
        return [204]
      })
      mockAxios.onPatch('/model-entries/30/chat-params').reply(200, settings)
      mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(
        200,
        JSON.stringify({
          result: { embeddings: [[0.25, 0.75]], n_tokens: 1, n_embd: 2 },
        }),
      )
      mockAxios
        .onPost(inferenceRoute('/chat/classifier'))
        .reply(200, JSON.stringify({ anger: 45.2 }))

      const wrapper = mountHomeView()
      try {
        await flushPromises()
        const input = wrapper.getComponent(ChatInput)
        await input.vm.$emit('send-message', 'Classify the next reply')
        await vi.waitFor(() => {
          expect(
            mockAxios.history.post.some(
              ({ url }) => url === '/model-entries/30/load',
            ),
          ).toBe(true)
        })
        if (ttsStatus === 200) {
          expect(
            wrapper.getComponent(ChatMessages).props('typingProgress'),
          ).toEqual({
            stage: 'switchingChatModel',
            text: 'Mocked response',
            speechClips: [
              { sourceEnd: 'Mocked response'.length, complete: true },
            ],
          })
          await wrapper.getComponent(ChatLoadModel).props('saveModelParams')!(
            secondChat.id,
            {
              ...catalog.chatSettings,
              temperature: 0.55,
            },
          )
        }
        finishSwitch()
        await vi.waitFor(() => expect(chat.requestPending).toBe(false))

        const encoderCall = chatApi.encodeChatInput.mock.calls[0][0]
        expect(encoderCall.modelEntryId).toBe(bertModel.id)
        expect(encoderCall.messages).toEqual([
          { role: 'user', content: 'Mocked response' },
        ])
        const posts = mockAxios.history.post.map(
          ({ url }) => turnRequest(url).operation ?? url,
        )
        expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledTimes(
          ttsStatus === null ? 0 : 1,
        )
        expect(posts.indexOf('/model-entries/30/load')).toBeGreaterThan(
          posts.lastIndexOf(
            ttsStatus === null ? '/chat/classifier' : '/chat/tts',
          ),
        )
        // A successful background switch stays silent and leaves speech warnings visible.
        expect(snackbarState.show).toBe(ttsStatus === 400)
        if (ttsStatus === 400)
          expect(snackbarState.message).toContain('Speech generation failed')
        expect(catalog.selectedModelId).toBe(secondChat.id)
        expect(catalog.modelSettings.temperature).toBe(
          ttsStatus === 200 ? 0.55 : 0.45,
        )
        expect(chat.messages.at(-1)?.emotion).toEqual({ anger: 45.2 })

        await input.vm.$emit('send-message', 'Use the new model')
        await vi.waitFor(() => expect(chat.requestPending).toBe(false))
        expect(chatApi.completeChat.mock.calls[1][0].modelEntryId).toBe(
          secondChat.id,
        )
        expect(
          chatApi.completeChat.mock.calls[1][0].chatParams.temperature,
        ).toBe(ttsStatus === 200 ? 0.55 : 0.45)
      } finally {
        finishSwitch()
        wrapper.unmount()
      }
    },
  )

  it('fetches the saved model selection', async () => {
    mountHomeView()
    await flushPromises()

    expect(modelApi.getSelection).toHaveBeenCalled()
  })

  it('shows backend RAM events and closes the subscription on unmount', async () => {
    const unsubscribe = vi.fn()
    const subscribe = vi.mocked(memoryApi.subscribeToMemoryUsage)
    subscribe.mockReturnValue(unsubscribe)
    const wrapper = mountHomeView()
    await flushPromises()
    expect(subscribe).toHaveBeenCalledOnce()
    const [update] = subscribe.mock.calls[0]
    update(512_000)
    await flushPromises()
    expect(wrapper.get('.chat-stats').text()).toMatch(/Memory\s*512 KB/)

    update(1_250_000_000)
    await flushPromises()
    expect(wrapper.get('.chat-stats').text()).toMatch(/Memory\s*1.3 GB/)

    wrapper.unmount()
    expect(unsubscribe).toHaveBeenCalledOnce()
  })

  it('reports an offline backend before fetching models and reconnects on retry', async () => {
    vi.mocked(frontendConfig.configureRequest).mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 503 },
    })
    const wrapper = mountHomeView()
    await flushPromises()
    expect(wrapper.text()).toContain('Could not connect to the backend')
    expect(mockAxios.history.get).toHaveLength(0)
    expect(wrapper.getComponent(ChatInput).props('disabled')).toBe(true)

    const retry = wrapper
      .findAll('button')
      .find((button) => button.text() === 'Retry connection')!
    await retry.trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('Could not connect to the backend')
    expect(wrapper.getComponent(ChatInput).props('disabled')).toBe(false)
    expect(modelApi.getSelection).toHaveBeenCalledOnce()
  })

  it.each([
    ['temporary 503', { isAxiosError: true, response: { status: 503 } }],
    ['timeout', { isAxiosError: true, code: 'ECONNABORTED' }],
  ])(
    'automatically resumes the same turn after a %s during refresh',
    async (_, failure) => {
      let backendAvailable = false
      mockAxios
        .onPost(inferenceRoute('/chat/completions'))
        .reply(() =>
          backendAvailable
            ? [200, 'Recovered response']
            : [503, { message: 'The Spring backend is unavailable.' }],
        )
      const wrapper = mountHomeView()
      await flushPromises()
      await wrapper
        .getComponent(ChatInput)
        .vm.$emit('send-message', 'Keep this request')
      await flushPromises()

      const turnId = readChatTurn()!.id
      expect(wrapper.text()).toContain('Could not connect to the backend')
      expect(mockAxios.history.delete).toHaveLength(0)
      wrapper.unmount()

      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
      try {
        vi.mocked(frontendConfig.configureRequest).mockRejectedValueOnce(
          failure,
        )
        const refreshed = mountHomeView()
        const transcript = refreshed.getComponent(ChatMessages)
        expect(transcript.get('.typing-toggle').text()).toBe(
          'Artificial intelligence is typing...',
        )
        await flushPromises()
        expect(transcript.props('typingTurnId')).toBe(turnId)
        expect(readChatTurn()?.id).toBe(turnId)
        backendAvailable = true
        await vi.advanceTimersByTimeAsync(5000)
        await flushPromises()
        expect(readChatTurn()).toBeNull()
        expect(transcript.props('typing')).toBe(false)
      } finally {
        vi.useRealTimers()
      }

      const completions = mockAxios.history.post.filter(
        ({ url }) => turnRequest(url).operation === '/chat/completions',
      )
      expect(completions.map(({ url }) => turnRequest(url).id)).toEqual([
        turnId,
        turnId,
      ])
      expect(
        completions.every(
          ({ headers }) => headers?.['X-Chat-Server'] === serverId,
        ),
      ).toBe(true)
      expect(
        chat.messages
          .filter(({ id }) => String(id).startsWith(turnId))
          .map(({ content }) => content),
      ).toEqual(['Keep this request', 'Recovered response'])
    },
  )

  it('clears the unfinished turn when the reconnect reaches a restarted Spring instance', async () => {
    const pending = createChatTurn(serverId, chatModel.id, 'Earlier prompt')
    saveChatTurn(pending)
    chat.messages.push({
      id: `${pending.id}:user`,
      role: 'user',
      content: pending.text,
    })
    vi.mocked(frontendConfig.configureRequest).mockResolvedValue(
      restartedServerId,
    )

    const wrapper = mountHomeView()
    await flushPromises()
    expect(readChatTurn()).toBeNull()
    expect(wrapper.getComponent(ChatMessages).props('typing')).toBe(false)
    expect(chatApi.completeChat).not.toHaveBeenCalled()
    expect(chat.messages.at(-1)?.content).toBe(pending.text)
    expect(snackbarState.message).toContain('The server restarted')

    await wrapper.getComponent(ChatInput).vm.$emit('send-message', 'A new turn')
    await flushPromises()
    expect(chatApi.completeChat).toHaveBeenCalledOnce()
    const step = vi.mocked(chatApi.completeChat).mock.calls[0][1]
    expect(step?.id).not.toBe(pending.id)
    expect(step?.serverId).toBe(restartedServerId)
  })

  it('stops a turn if Spring restarts between text generation and speech', async () => {
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
    })
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(410)
    vi.mocked(frontendConfig.configureRequest)
      .mockResolvedValueOnce(serverId)
      .mockResolvedValueOnce(restartedServerId)
    const wrapper = mountHomeView()
    await flushPromises()

    await wrapper
      .getComponent(ChatInput)
      .vm.$emit('send-message', 'Stop on restart')
    await flushPromises()
    expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledOnce()
    expect(chatApi.completeChat).toHaveBeenCalledOnce()
    expect(chat.messages.at(-1)?.role).toBe('user')
    expect(readChatTurn()).toBeNull()
    expect(frontendConfig.configureRequest).toHaveBeenCalledTimes(2)
    expect(wrapper.getComponent(ChatInput).props('disabled')).toBe(false)
  })

  it('checks for reconnection every five seconds and stops after three automatic attempts', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      const pending = createChatTurn(
        serverId,
        chatModel.id,
        'Waiting for Wi-Fi',
      )
      saveChatTurn(pending)
      const configure = vi.mocked(frontendConfig.configureRequest)
      configure.mockRejectedValue({
        isAxiosError: true,
        response: { status: 503 },
      })
      const wrapper = mountHomeView()
      await flushPromises()
      expect(configure).toHaveBeenCalledOnce()

      for (let attempt = 1; attempt <= 3; attempt++) {
        await vi.advanceTimersByTimeAsync(4999)
        expect(configure).toHaveBeenCalledTimes(attempt)
        await vi.advanceTimersByTimeAsync(1)
        expect(configure).toHaveBeenCalledTimes(attempt + 1)
      }
      await vi.advanceTimersByTimeAsync(15000)
      expect(configure).toHaveBeenCalledTimes(4)
      expect(readChatTurn()?.id).toBe(pending.id)
      expect(wrapper.getComponent(ChatMessages).props('typing')).toBe(true)
      expect(chatApi.completeChat).not.toHaveBeenCalled()
    } finally {
      vi.useRealTimers()
    }
  })

  it('allows edits and saves during a turn while keeping its prompt and feature settings fixed', async () => {
    const ttsParamsUrl = `/model-entries/${ttsModel.id}/chat-params`
    let ttsParams = { ...catalog.chatSettings, maxTokens: 300 }
    let finishCompletion!: () => void
    const completion = new Promise<void>((resolve) => {
      finishCompletion = resolve
    })
    mockAxios.onGet('/model-entries').reply(200, [chatModel, ttsModel])
    mockAxios.onGet('/feature-slots').reply(200, {
      ...disabledSpeech,
      ttsModelId: ttsModel.id,
    })
    mockAxios.onGet(ttsParamsUrl).reply(() => [200, ttsParams])
    mockAxios.onPatch(ttsParamsUrl).reply(({ data }) => {
      ttsParams = { ...ttsParams, ...patchedFields(data) }
      return [200, ttsParams]
    })
    mockAxios.onPost(inferenceRoute('/chat/completions')).reply(async () => {
      await completion
      return [200, 'The reply.']
    })
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
    mockAxios
      .onPost('/chat-states')
      .reply(200, { id: 6, timestamp: '2026-01-01T00:00:00' })

    const wrapper = mountHomeView()
    try {
      await flushPromises()
      const input = wrapper.getComponent(ChatInput)
      const transcript = wrapper.getComponent(ChatMessages)
      await input.vm.$emit('send-message', 'Original prompt')
      await vi.waitFor(() =>
        expect(chatApi.completeChat).toHaveBeenCalledOnce(),
      )
      const userId = `${readChatTurn()!.id}:user`
      await transcript.vm.$emit('edit-message', 1)
      expect(transcript.props('editing')).toEqual([1])
      await transcript.vm.$emit('update-message-content', {
        id: 1,
        content: 'Updated message',
      })
      expect(transcript.props('editing')).toEqual([1])
      await transcript.vm.$emit('finish-editing-message', 1)
      await transcript.vm.$emit('delete-message', userId)

      const registry = wrapper.getComponent(ChatLoadModel)
      expect(registry.props('disabled')).toBe(true)
      expect(registry.props('allowModelParams')).toBe(true)
      await registry.props('saveModelParams')!(ttsModel.id, {
        maxTokens: 600,
      })

      const settingsMenu = wrapper.getComponent(ApplicationSettings)
      expect(settingsMenu.props('saveDisabled')).toBe(false)
      await settingsMenu.vm.$emit('save-state')
      await flushPromises()
      const save = mockAxios.history.post.find(
        ({ url }) => url === '/chat-states',
      )!
      expect(
        JSON.parse(save.data).messages.map(
          ({ content }: { content: string }) => content,
        ),
      ).toEqual(['', 'Updated message'])
      expect(chat.requestPending).toBe(true)

      const states = await openSavedStatePicker(wrapper)
      expect(states.props('loadDisabled')).toBe(true)
      await states.vm.$emit('load-state', 6)
      expect(
        mockAxios.history.post.some(({ url }) => url?.endsWith('/restore')),
      ).toBe(false)
      expect(chatApi.completeChat).toHaveBeenCalledWith(
        expect.objectContaining({
          messages: [
            { role: 'system', content: '' },
            { role: 'assistant', content: 'Hello World' },
            { role: 'user', content: 'Original prompt' },
          ],
        }),
        expect.anything(),
      )

      finishCompletion()
      await vi.waitFor(() => expect(transcript.props('typing')).toBe(false))
      expect(
        vi.mocked(chatApi.synthesizeSpeechClip).mock.calls[0][0].chatParams
          .maxTokens,
      ).toBe(300)
      expect(states.props('loadDisabled')).toBe(false)

      await input.vm.$emit('send-message', 'Another prompt')
      await vi.waitFor(() =>
        expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledTimes(2),
      )
      expect(
        vi.mocked(chatApi.synthesizeSpeechClip).mock.calls[1][0].chatParams
          .maxTokens,
      ).toBe(600)
      await vi.waitFor(() => expect(transcript.props('typing')).toBe(false))
    } finally {
      finishCompletion()
    }
  })

  it.each([
    '/chat/completions:0',
    '/chat/classifier:0',
    '/chat/encoder:1',
    '/chat/tts:0',
    '/chat/tts/stream:0',
  ])(
    'reconnects after refresh during %s and records the reply once',
    async (pausedStep) => {
      const text = 'One small reply. Another small reply.'
      const streaming = pausedStep === '/chat/tts/stream:0'
      const firstEnd = 'One small reply. '.length
      const embeddings = JSON.stringify({
        result: { embeddings: [[0.5, 0.5]], n_tokens: 1, n_embd: 2 },
      })
      const pending = new Map<string, Promise<[number, string]>>()
      let finishPausedStep!: () => void
      const pause = new Promise<void>((resolve) => {
        finishPausedStep = resolve
      })
      for (const [path, result] of [
        ['/chat/completions', text],
        ['/chat/encoder', embeddings],
        ['/chat/classifier', JSON.stringify({ joy: 90 })],
        ['/chat/tts', 'AQI='],
        ['/chat/tts/stream', 'UklGRg=='],
      ]) {
        mockAxios
          .onPost(inferenceRoute(path as keyof typeof inferencePaths))
          .reply((config) => {
            const { id, index } = turnRequest(config.url)
            const step = `${path}:${index}`
            const key = `${id}:${step}`
            let response = pending.get(key)
            if (!response) {
              response = (step === pausedStep ? pause : Promise.resolve()).then(
                () => [200, step === '/chat/tts:1' ? 'AwQ=' : result],
              )
              pending.set(key, response)
            }
            return response
          })
      }
      mockAxios.onGet('/model-entries').reply(200, [
        chatModel,
        bertModel,
        t5Model,
        {
          ...ttsModel,
          ttsParams: { ...DEFAULT_TTS_PARAMS, streamGeneration: streaming },
        },
      ])
      mockAxios.onGet('/feature-slots').reply(200, {
        ...fullFeatureSlots,
        encoderScope: 'PER_SENTENCE',
      })

      try {
        const first = mountHomeView()
        await flushPromises()
        await first
          .getComponent(ChatInput)
          .vm.$emit('send-message', 'Keep this turn')
        const turnId = readChatTurn()!.id
        const resumedStep = `${turnId}:${pausedStep}`
        await vi.waitFor(() => expect(pending.has(resumedStep)).toBe(true))
        const messages = first.getComponent(ChatMessages)
        expect(messages.props('typing')).toBe(true)
        const previewUrl = `/chat/turns/${turnId}/preview`
        mockAxios.onGet(previewUrl).reply(200, {
          text: 'One small',
          complete: false,
          completedSpeechClips: streaming ? [0] : [],
        })
        await messages.get('.typing-toggle').trigger('click')
        const previewText =
          pausedStep === '/chat/completions:0' ? 'One small' : text
        await vi.waitFor(() =>
          expect(messages.get('.preview-text').text()).toBe(previewText),
        )
        const deletedPrompt = pausedStep === '/chat/completions:0'
        if (deletedPrompt)
          await messages.vm.$emit('delete-message', `${turnId}:user`)
        const signal = vi.mocked(chatApi.completeChat).mock.calls[0][1]?.signal
        expect(signal?.aborted).toBe(false)
        window.dispatchEvent(new Event('pagehide'))
        expect(signal?.aborted).toBe(true)
        first.unmount()

        disposePinia(pinia)
        initializeStores()
        expect(chat.requestPending).toBe(false)
        const refreshed = mountHomeView()
        expect(refreshed.getComponent(ChatMessages).props('typing')).toBe(true)
        await vi.waitFor(() => {
          const requests = mockAxios.history.post.filter(({ url }) => {
            const { id, operation, index } = turnRequest(url)
            return `${id}:${operation}:${index}` === resumedStep
          })
          expect(requests).toHaveLength(2)
        })
        const resumedMessages = refreshed.getComponent(ChatMessages)
        expect(resumedMessages.props('typing')).toBe(true)
        expect(resumedMessages.props('typingTurnId')).toBe(turnId)
        expect(
          resumedMessages.get('.typing-toggle').attributes('aria-expanded'),
        ).toBe('true')
        await vi.waitFor(() =>
          expect(resumedMessages.get('.preview-text').text()).toBe(previewText),
        )
        const stages = new Map([
          ['/chat/completions:0', 'generatingReply'],
          ['/chat/classifier:0', 'analyzingEmotion'],
          ['/chat/encoder:1', 'encodingSpeech'],
          ['/chat/tts:0', 'generatingSpeech'],
          ['/chat/tts/stream:0', 'generatingSpeech'],
        ])
        const progress = () =>
          refreshed.getComponent(ChatMessages).props('typingProgress')
        expect(progress()?.stage).toBe(stages.get(pausedStep))
        if (streaming) {
          await vi.waitFor(() =>
            expect(resumedMessages.get('.preview-text strong').text()).toBe(
              'One small reply.',
            ),
          )
        }
        if (pausedStep === '/chat/tts:0') {
          await vi.waitFor(() =>
            expect(progress()?.speechClips).toEqual([
              { sourceEnd: firstEnd, complete: false },
              { sourceEnd: text.length, complete: true },
            ]),
          )
          expect(
            vi
              .mocked(chatApi.synthesizeSpeechClip)
              .mock.calls.every(
                ([request]) => request.ttsParams.concurrentContexts === 2,
              ),
          ).toBe(true)
        }
        finishPausedStep()

        await vi.waitFor(() => expect(readChatTurn()).toBeNull())
        expect(refreshed.getComponent(ChatMessages).props('typing')).toBe(false)
        const turnMessages = chat.messages.filter(({ id }) =>
          String(id).startsWith(turnId),
        )
        expect(turnMessages.map(({ content }) => content)).toEqual(
          deletedPrompt ? [text] : ['Keep this turn', text],
        )
        expect(turnMessages.at(-1)?.sentenceEmotions).toEqual([
          { start: 0, end: firstEnd - 1, scores: { joy: 90 } },
          { start: firstEnd, end: text.length, scores: { joy: 90 } },
        ])
        const tracks = turnMessages.at(-1)?.audio as string[]
        if (streaming) {
          expect(tracks).toEqual(['data:audio/wav;base64,UklGRg=='])
        } else {
          expect(
            tracks.map((track) => atob(track.split(',')[1]).charCodeAt(44)),
          ).toEqual([1, 3])
        }
        expect(pending.size).toBe(streaming ? 7 : 8)
        expect(
          mockAxios.history.delete.some(
            ({ url }) => url === `/chat/turns/${turnId}`,
          ),
        ).toBe(true)
      } finally {
        finishPausedStep()
      }
    },
  )

  it.each([200, 409])(
    'waits for an in-flight slot update before saving (HTTP %i)',
    async (status) => {
      const wrapper = mountHomeView()
      await flushPromises()
      const pending = deferred<[number, unknown]>()
      mockAxios.onPatch('/feature-slots').reply(() => pending.promise)
      mockAxios.onPost('/chat-states').reply(201, { id: 8 })
      const updating = patchFeatureSlots([
        { op: 'replace', path: '/ttsModelId', value: null },
      ]).catch(() => null)
      wrapper
        .getComponent(ApplicationSettings)
        .vm.$emit('save-state', 'After changes')
      await flushPromises()
      const posts = () =>
        mockAxios.history.post.filter(({ url }) => url === '/chat-states')
      expect(posts()).toHaveLength(0)
      pending.resolve([status, disabledSpeech])
      await updating
      await flushPromises()
      expect(posts()).toHaveLength(status === 200 ? 1 : 0)
    },
  )

  it('restores the associated model and transcript from a saved state', async () => {
    const otherModel: ModelEntry = {
      ...chatModel,
      id: 30,
      label: 'Other chat model',
    }
    mockAxios.onGet('/model-entries').reply(200, [chatModel, otherModel])
    mockAxios.onPost('/chat-states/6/restore').reply(200, {
      id: 6,
      modelEntryId: otherModel.id,
      modelEntries: [chatModel, otherModel],
      modelChatParams: {},
      configuration: { featureSlots: disabledSpeech, chatFlow: [] },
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

    expect(catalog.selectedModelId).toBe(otherModel.id)
    expect(catalog.modelSettings.temperature).toBe(0.5)
    expect(mockAxios.history.put).toHaveLength(0)
    expect(chat.messages.map((message) => message.content)).toEqual([
      'Saved prompt',
    ])
  })

  it('restores the working catalog and saves the name, drafts, preferences and generated audio', async () => {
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
    const audio = ['data:audio/wav;base64,AQI=']
    const preferences = {
      theme: 'light',
      locale: 'en',
      audioVolume: 0.6,
      textDraft: 'Unsent words',
      imageDraft: 'Landscape',
      negativePrompt: 'Haze',
      imageMode: false,
      imageToImage: false,
      pausedModelId: null,
      pausedTriggerPercent: null,
    }
    const draftReferences = [
      { name: 'a.jpg', url: 'data:image/jpeg;base64,AA==' },
    ]
    mockAxios.onPost('/chat-states/6/restore').reply(200, {
      id: 6,
      preferences,
      draftReferences,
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
          audio,
          emotion: { anger: 39 },
          sentenceEmotions: [{ start: 0, end: 15, scores: { joy: 82 } }],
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
    expect(catalog.selectedModelId).toBe(restoredModel.id)
    expect(catalog.modelSettings.scratchPad).toBe('Recovered notes')
    expect(chat.messages[0].audio).toEqual(audio)
    expect(localStorage.getItem('llama-chat-audio-volume')).toBe('0.6')
    expect(wrapper.findComponent(ChatStateSelect).exists()).toBe(false)

    await wrapper
      .getComponent(ApplicationSettings)
      .vm.$emit('save-state', 'My second save')
    await flushPromises()
    const request = mockAxios.history.post.find(
      ({ url }) => url === '/chat-states',
    )!
    expect(JSON.parse(request.data)).toMatchObject({
      name: 'My second save',
      preferences,
      draftReferences,
      modelEntryId: restoredModel.id,
    })
    expect(JSON.parse(request.data).messages).toEqual([
      { role: 'system', content: 'Recovered system prompt' },
      {
        role: 'assistant',
        content: 'Recovered reply',
        audio,
        emotion: { anger: 39 },
        sentenceEmotions: [{ start: 0, end: 15, scores: { joy: 82 } }],
      },
    ])
    expect(chat.messages[0].audio).toEqual(audio)
    chat.updateMessage(12, 'Recovered reply')
    expect(chat.messages[0].sentenceEmotions).toHaveLength(1)
    chat.updateMessage(12, 'Edited reply')
    expect(chat.messages[0].sentenceEmotions).toBeUndefined()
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
    const rule: ChatFlowRuleSettings = {
      id: 1,
      previousModels: [],
      targetModelId: second.id,
      emotions: [
        { category: 'anger', operator: 'GT', threshold: 30, join: 'AND' },
      ],
    }
    const entries = [chatModel, second, bertModel, alternateTtsModel]
    let activeProfiles = {
      [chatModel.id]: firstProfile,
      [second.id]: secondProfile,
    }
    let activeSlots = disabledSpeech
    let activeRules: ChatFlowRuleSettings[] = []
    mockAxios.onGet('/model-entries').reply(200, entries)
    for (const id of [chatModel.id, second.id]) {
      mockAxios
        .onGet(`/model-entries/${id}/chat-params`)
        .reply(() => [200, activeProfiles[id]])
      mockAxios
        .onPatch(`/model-entries/${id}/chat-params`)
        .reply(({ data }) => {
          activeProfiles[id] = { ...activeProfiles[id], ...patchedFields(data) }
          return [200, activeProfiles[id]]
        })
    }
    mockAxios.onGet('/feature-slots').reply(() => [200, activeSlots])
    mockAxios.onPatch('/feature-slots').reply(({ data }) => {
      activeSlots = { ...activeSlots, ...patchedFields(data) }
      return [200, activeSlots]
    })
    mockAxios.onGet('/chat-flow').reply(() => [200, { rules: activeRules }])
    mockAxios.onPatch('/chat-flow').reply(({ data }) => {
      activeRules = patchRuleFixture(activeRules, data)
      return [200, { rules: activeRules }]
    })
    mockAxios.onPost('/model-entries/10/load').reply(204)
    mockAxios.onPost('/model-entries/30/load').reply(204)
    mockAxios.onPost(inferenceRoute('/chat/encoder')).reply(
      200,
      JSON.stringify({
        result: { embeddings: [[0.25, 0.75]], n_tokens: 1, n_embd: 2 },
      }),
    )
    mockAxios
      .onPost(inferenceRoute('/chat/classifier'))
      .reply(200, JSON.stringify({ anger: 45.2 }))
    mockAxios.onPost(inferenceRoute('/chat/tts')).reply(200, 'AQI=')
    mockAxios
      .onPost('/chat-states')
      .reply(200, { id: 8, timestamp: '2026-01-01T00:00:00' })
    mockAxios.onPost('/chat-states/6/restore').reply(() => {
      activeProfiles = {
        [chatModel.id]: firstProfile,
        [second.id]: secondProfile,
      }
      activeSlots = slots
      activeRules = [rule]
      return [
        200,
        {
          id: 6,
          modelEntryId: chatModel.id,
          modelEntries: entries,
          chatParams: firstProfile,
          modelChatParams: activeProfiles,
          configuration: { featureSlots: activeSlots, chatFlow: activeRules },
          messages: [],
        },
      ]
    })
    mockAxios.onPost('/chat-states/7/restore').reply(() => {
      const newerProfile = { ...secondProfile, scratchPad: 'Newer notes' }
      activeProfiles = {
        [chatModel.id]: { ...firstProfile, temperature: 0.81 },
        [second.id]: newerProfile,
      }
      activeSlots = disabledSpeech
      activeRules = []
      return [
        200,
        {
          id: 7,
          modelEntryId: second.id,
          modelEntries: entries,
          chatParams: newerProfile,
          modelChatParams: activeProfiles,
          configuration: { featureSlots: activeSlots, chatFlow: activeRules },
          messages: [],
        },
      ]
    })

    const wrapper = mountHomeView(undefined, { Teleport: true })
    await flushPromises()
    const picker = await openSavedStatePicker(wrapper)
    const selectModel = async (id: number) => {
      await wrapper.getComponent(ChatLoadModel).vm.$emit('model-selected', id)
      await flushPromises()
    }
    await picker.vm.$emit('load-state', 6)
    await flushPromises()
    expect(catalog.modelSettings.systemMessage).toBe('First saved prompt')
    expect(catalog.modelSettings.scratchPad).toBe('First saved notes')
    await selectModel(second.id)
    expect(catalog.modelSettings.temperature).toBe(0.31)
    expect(catalog.modelSettings.systemMessage).toBe('Second saved prompt')
    expect(catalog.modelSettings.scratchPad).toBe('Second saved notes')
    const controls = wrapper.getComponent(ChatSettings)
    await controls.setValue(
      { ...controls.props('settings'), scratchPad: 'Edited in this chat' },
      'settings',
    )
    await selectModel(chatModel.id)
    expect(catalog.modelSettings.scratchPad).toBe('First saved notes')

    await wrapper
      .getComponent(ChatInput)
      .vm.$emit('send-message', 'Use the saved flow')
    await vi.waitFor(() => expect(catalog.selectedModelId).toBe(second.id))
    expect(chatApi.synthesizeSpeechClip).toHaveBeenCalledWith(
      expect.objectContaining({ modelEntryId: alternateTtsModel.id }),
      expect.objectContaining({ id: expect.any(String) }),
      undefined,
    )
    expect(catalog.modelSettings.temperature).toBe(0.31)
    expect(catalog.modelSettings.scratchPad).toBe('Edited in this chat')
    expect(
      mockAxios.history.get.some(
        ({ url }) => url === '/model-entries/30/chat-params',
      ),
    ).toBe(true)
    expect(mockAxios.history.get.some(({ url }) => url === '/chat-flow')).toBe(
      true,
    )

    const featureDialog = wrapper.getComponent(FeatureSlotsDialog)
    await featureDialog.get('button').trigger('click')
    await flushPromises()
    for (const field of featureDialog.findAllComponents(VSelect)) {
      await field.vm.$emit('update:modelValue', null)
      await flushPromises()
    }
    await featureDialog
      .findAll('button')
      .find((button) => button.text() === 'Done')!
      .trigger('click')
    expect(activeSlots).toMatchObject(disabledSpeech)

    const flowDialog = wrapper.getComponent(ChatFlowDialog)
    await flowDialog.get('button').trigger('click')
    await flushPromises()
    await flowDialog.get('button[aria-label="Remove rule"]').trigger('click')
    await flushPromises()
    await flowDialog
      .findAll('button')
      .find((button) => button.text() === 'Done')!
      .trigger('click')
    expect(activeRules).toEqual([])
    await wrapper.getComponent(ApplicationSettings).vm.$emit('save-state')
    await flushPromises()
    expect(mockAxios.history.patch.map(({ url }) => url)).toEqual([
      '/model-entries/30/chat-params',
      '/feature-slots',
      '/feature-slots',
      '/chat-flow',
    ])
    const saved = mockAxios.history.post.find(
      ({ url }) => url === '/chat-states',
    )!
    const body = JSON.parse(saved.data)
    expect(body).toMatchObject({
      modelEntryId: second.id,
      chatParams: { scratchPad: 'Edited in this chat' },
    })
    expect(body).not.toHaveProperty('modelChatParams')
    expect(body).not.toHaveProperty('configuration')

    const reopenedPicker = await openSavedStatePicker(wrapper)
    await reopenedPicker.vm.$emit('load-state', 7)
    await flushPromises()
    expect(catalog.modelSettings.scratchPad).toBe('Newer notes')
    await selectModel(chatModel.id)
    expect(catalog.modelSettings.temperature).toBe(0.81)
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
      expect(catalog.selectedModelId).toBe(chatModel.id)
      await wrapper
        .getComponent(ChatLoadModel)
        .vm.$emit('entry-deleted', chatModel.id)
      await flushPromises()
      expect(catalog.models).toEqual([fallback])
      expect(catalog.selectedModelId).toBe(fallback.id)
      expect(catalog.modelSettings.temperature).toBe(0.43)
    } finally {
      wrapper.unmount()
    }
  })
})

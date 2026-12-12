import { flushPromises, mount } from '@vue/test-utils'
import type { Window } from 'happy-dom'
import { nextTick } from 'vue'
import { describe, it, expect, vi } from 'vitest'
import ChatLoadModel from '@/components/chat/settings/ChatLoadModel.vue'
import { DEFAULT_SUMMARY_PARAMS, DEFAULT_TTS_PARAMS } from '@/types'
import * as catalogApi from '@/api/model-entry'
import {
  VAutocomplete,
  VCheckbox,
  VNumberInput,
  VSelect,
  VTextarea,
} from 'vuetify/components'
import OrderedRuleCard from '@/components/chat/settings/OrderedRuleCard.vue'
import { patchRuleFixture } from '../../../utils/rule-patch-fixture'
import MockAdapter from 'axios-mock-adapter'
import request from '@/utils/request'
import * as frontendConfig from '@/utils/frontend-config'
import { createPinia } from 'pinia'
import { useModelCatalogStore } from '@/store/modelCatalogStore'

describe('ChatLoadModel.vue', () => {
  const { chatSettings } = useModelCatalogStore(createPinia())
  const defaultProps = {
    models: [
      {
        id: 42,
        label: 'Model One',
        path: '/models/chat.gguf',
        gpuLayers: 0,
        purpose: 'CHAT' as const,
      },
      {
        id: 71,
        label: 'Parler',
        path: '/models/parler.gguf',
        gpuLayers: 0,
        purpose: 'TTS' as const,
      },
    ],
    activeModelId: 42,
    disabled: false,
  }

  it('keeps the load and done labels short on small screens', async () => {
    const { happyDOM, innerWidth } = window as unknown as Window
    happyDOM.setViewport({ width: 960 })
    const wrapper = mount(ChatLoadModel, {
      props: defaultProps,
      global: { stubs: { Teleport: true } },
    })

    try {
      await wrapper.get('button').trigger('click')
      const load = wrapper.get('button[aria-label="Load Model"]')
      const done = wrapper
        .findAll('button')
        .find((button) => button.text() === 'Done')!
      expect(load.text()).toBe('Load')
      expect(done.text()).toBe('Done')

      happyDOM.setViewport({ width: 390 })
      await nextTick()
      expect(load.text()).toBe('Load')
      expect(done.text()).toBe('Done')

      await load.trigger('click')
      expect(wrapper.emitted('model-selected')).toEqual([[42]])
    } finally {
      wrapper.unmount()
      happyDOM.setViewport({ width: innerWidth })
    }
  })

  it('saves a model entry from the empty catalog', async () => {
    const settings = {
      label: 'New model',
      path: '/models/new chat.gguf',
      gpuLayers: 12,
      purpose: 'CHAT' as const,
    }
    const entry = { ...settings, id: 105 }
    const api = new MockAdapter(request)
    api.onPost('/model-entries').reply(201, entry)
    const wrapper = mount(ChatLoadModel, {
      props: { models: [], activeModelId: null },
      global: { stubs: { Teleport: true } },
    })

    try {
      await wrapper.get('button').trigger('click')
      const fields = wrapper.findAll('input[required]')
      await fields[0].setValue(settings.label)
      await fields[1].setValue(settings.path)
      await fields[2].setValue(String(settings.gpuLayers))
      expect(
        wrapper.get('button[type="submit"]').attributes('disabled'),
      ).toBeUndefined()
      await wrapper.get('form').trigger('submit')
      await flushPromises()

      expect(api.history.post).toHaveLength(1)
      expect(JSON.parse(api.history.post[0].data)).toEqual(settings)
      expect(wrapper.emitted('entry-saved')).toEqual([[entry]])
    } finally {
      wrapper.unmount()
      api.restore()
    }
  })
  it('edits GPU layers on change and waits for the request before closing', async () => {
    const parler = defaultProps.models[1]
    const updated = { ...parler, gpuLayers: 24 }
    const api = new MockAdapter(request)
    let finishSave!: () => void
    const pending = new Promise<void>((resolve) => {
      finishSave = resolve
    })
    api.onPatch(`/model-entries/${parler.id}`).reply(async () => {
      await pending
      return [200, updated]
    })
    const wrapper = mount(ChatLoadModel, {
      props: defaultProps,
      global: { stubs: { Teleport: true } },
    })

    try {
      const edit = wrapper
        .findAll('button')
        .find((button) => button.text() === 'Registered models')
      await edit?.trigger('click')
      const picker = wrapper.getComponent(VAutocomplete)
      expect(picker.props('items')).toContainEqual(parler)
      await picker.vm.$emit('update:modelValue', parler.id)
      const layers = wrapper.get('input[type="number"]')
      layers.element.value = '24'
      await layers.trigger('input')
      expect(api.history.patch).toHaveLength(0)
      await layers.trigger('change')
      await flushPromises()

      expect(api.history.patch).toHaveLength(1)
      expect(api.history.patch[0].url).toBe(`/model-entries/${updated.id}`)
      expect(JSON.parse(api.history.patch[0].data)).toEqual([
        { op: 'replace', path: '/gpuLayers', value: 24 },
      ])
      expect(wrapper.emitted('entry-saved')).toBeUndefined()
      await wrapper
        .findAll('button')
        .find((button) => button.text() === 'Done')!
        .trigger('click')
      expect(
        wrapper.getComponent({ name: 'VDialog' }).props('modelValue'),
      ).toBe(true)
      finishSave()
      await flushPromises()
      expect(
        wrapper.getComponent({ name: 'VDialog' }).props('modelValue'),
      ).toBe(false)
      expect(wrapper.emitted('entry-saved')).toEqual([[updated]])
    } finally {
      finishSave()
      wrapper.unmount()
      api.restore()
    }
  })
  it('deletes a registered model after confirmation', async () => {
    const parler = defaultProps.models[1]
    const remove = vi.spyOn(catalogApi, 'deleteModelEntry').mockResolvedValue()
    const wrapper = mount(ChatLoadModel, {
      props: defaultProps,
      global: { stubs: { Teleport: true } },
    })

    try {
      const button = (label: string) =>
        wrapper.findAll('button').find((item) => item.text() === label)
      expect(wrapper.text()).toContain('Manage Settings')
      await button('Registered models')?.trigger('click')
      await wrapper
        .getComponent(VAutocomplete)
        .vm.$emit('update:modelValue', parler.id)
      await button('Delete model')?.trigger('click')
      expect(wrapper.text()).toContain('“Parler”')
      expect(remove).not.toHaveBeenCalled()

      await button('Done')?.trigger('click')
      expect(wrapper.getComponent(VAutocomplete).props('modelValue')).toBe(
        parler.id,
      )
      expect(remove).not.toHaveBeenCalled()

      await button('Delete model')?.trigger('click')
      await button('Delete model')?.trigger('click')
      await flushPromises()
      expect(remove).toHaveBeenCalledExactlyOnceWith(parler.id)
      expect(wrapper.emitted('entry-deleted')).toEqual([[parler.id]])
    } finally {
      wrapper.unmount()
      remove.mockRestore()
    }
  })

  it('saves Parler parameters on change in Registered Models', async () => {
    const serverLimit = vi
      .spyOn(frontendConfig, 'getMaxSpeechContexts')
      .mockReturnValue(12)
    const parler = defaultProps.models[1]
    const modelUrl = `/model-entries/${parler.id}`
    const paramsUrl = modelUrl + '/chat-params'
    const settings = {
      ...chatSettings,
      contextSize: 4096,
      temperature: 1,
    }
    const api = new MockAdapter(request)
    api.onGet(paramsUrl).reply(200, settings)
    api.onPatch(paramsUrl).reply(200, settings)
    api.onPatch(modelUrl).reply(200, parler)
    const wrapper = mount(ChatLoadModel, {
      props: defaultProps,
      global: { stubs: { Teleport: true } },
    })

    try {
      const button = (label: string) =>
        wrapper.findAll('button').find((item) => item.text() === label)!
      await button('Registered models').trigger('click')
      await wrapper
        .getComponent(VAutocomplete)
        .vm.$emit('update:modelValue', parler.id)
      await button('Model parameters').trigger('click')
      await flushPromises()
      const context = wrapper
        .findAllComponents(VNumberInput)
        .find((item) => item.props('modelValue') === 4096)!
        .get('input')
      await context.trigger('focus')
      context.element.value = '2048'
      await context.trigger('input')
      expect(api.history.patch).toHaveLength(0)
      await context.trigger('change')
      await flushPromises()

      expect(api.history.patch).toHaveLength(1)
      expect(JSON.parse(api.history.patch[0].data)).toEqual(
        expect.arrayContaining([
          { op: 'replace', path: '/contextSize', value: 2048 },
        ]),
      )
      const concurrent = wrapper
        .getComponent({ name: 'ModelChatParams' })
        .getComponent(VNumberInput)
      expect(concurrent.props('modelValue')).toBe(2)
      await concurrent.vm.$emit('update:modelValue', 1)
      await flushPromises()
      expect(JSON.parse(api.history.patch[1].data)).toEqual(
        expect.arrayContaining([
          { op: 'replace', path: '/ttsParams/concurrentContexts', value: 1 },
        ]),
      )

      await wrapper.get('input[value="memory"]').setValue(true)
      await flushPromises()
      expect(wrapper.text()).toContain(
        'Each context is configured for 2,048 tokens.',
      )
      expect(wrapper.text()).toContain(
        'This server allows up to 12 concurrent speech contexts.',
      )
      expect(wrapper.text()).not.toContain('up to 8')
      expect(JSON.parse(api.history.patch[2].data)).toEqual(
        expect.arrayContaining([
          { op: 'replace', path: '/ttsParams/gpuMemoryBudgetMiB', value: 4096 },
        ]),
      )
      const budget = wrapper
        .findAllComponents(VNumberInput)
        .find((input) => input.props('label') === 'GPU memory target (MiB)')!
      await budget.vm.$emit('update:modelValue', 7885)
      await flushPromises()
      expect(JSON.parse(api.history.patch[3].data)).toEqual(
        expect.arrayContaining([
          { op: 'replace', path: '/ttsParams/gpuMemoryBudgetMiB', value: 7885 },
        ]),
      )
      expect(concurrent.exists()).toBe(false)

      await wrapper.get('input[value="true"]').setValue(true)
      await flushPromises()
      expect(wrapper.find('input[value="memory"]').exists()).toBe(false)
      expect(wrapper.text()).toContain('play_steps')
      expect(JSON.parse(api.history.patch[4].data)).toEqual(
        expect.arrayContaining([
          { op: 'replace', path: '/ttsParams/streamGeneration', value: true },
        ]),
      )

      await wrapper.get('input[value="false"]').setValue(true)
      await flushPromises()
      expect(wrapper.get('input[value="memory"]').element).toHaveProperty(
        'checked',
        true,
      )
      await wrapper.get('input[value="count"]').setValue(true)
      await flushPromises()
      expect(JSON.parse(api.history.patch[6].data)).toEqual(
        expect.arrayContaining([
          { op: 'replace', path: '/ttsParams/gpuMemoryBudgetMiB', value: null },
        ]),
      )
      expect(wrapper.emitted('entry-saved')).toBeUndefined()
    } finally {
      wrapper.unmount()
      api.restore()
      serverLimit.mockRestore()
    }
  })

  it('saves the final user message and compaction percentages on the summary model profile', async () => {
    const summary = {
      ...defaultProps.models[0],
      id: 91,
      label: 'Summarizer',
      purpose: 'SUMMARY' as const,
      summaryParams: {
        ...DEFAULT_SUMMARY_PARAMS,
        triggerPercent: 68,
        batchPercent: 22,
        lastUserMessage: 'Summarize the decisions.',
      },
    }
    const modelUrl = `/model-entries/${summary.id}`
    const api = new MockAdapter(request)
    api.onGet(modelUrl + '/chat-params').reply(200, chatSettings)
    api.onPatch(modelUrl).reply(200, summary)
    const wrapper = mount(ChatLoadModel, {
      props: { ...defaultProps, models: [...defaultProps.models, summary] },
      global: { stubs: { Teleport: true } },
    })

    try {
      const button = (label: string) =>
        wrapper.findAll('button').find((item) => item.text() === label)!
      await button('Registered models').trigger('click')
      await wrapper
        .getComponent(VAutocomplete)
        .vm.$emit('update:modelValue', summary.id)
      await button('Model parameters').trigger('click')
      await flushPromises()

      const [systemMessage, lastUserMessage] =
        wrapper.findAllComponents(VTextarea)
      expect(systemMessage.props('label')).toBe('Summary system message')
      expect(lastUserMessage.props('label')).toBe('Last user message')
      expect(lastUserMessage.get('textarea').element.value).toBe(
        'Summarize the decisions.',
      )
      await lastUserMessage.get('textarea').setValue('Summarize the timeline.')
      await flushPromises()

      const numberField = (label: string) =>
        wrapper
          .findAllComponents(VNumberInput)
          .find((input) => input.props('label') === label)!
      const threshold = numberField('Summarize at context usage')
      const batch = numberField('Context share to summarize')
      expect(threshold.props('modelValue')).toBe(68)
      expect(batch.props('modelValue')).toBe(22)
      await threshold.vm.$emit('update:modelValue', 70)
      await flushPromises()
      await batch.vm.$emit('update:modelValue', 28)
      await flushPromises()
      await wrapper.getComponent(VCheckbox).get('input').setValue(false)
      await flushPromises()

      expect(
        api.history.patch.map(({ url, data }) => [url, JSON.parse(data)]),
      ).toEqual([
        [
          modelUrl,
          [
            {
              op: 'replace',
              path: '/summaryParams/lastUserMessage',
              value: 'Summarize the timeline.',
            },
          ],
        ],
        [
          modelUrl,
          [{ op: 'replace', path: '/summaryParams/triggerPercent', value: 70 }],
        ],
        [
          modelUrl,
          [{ op: 'replace', path: '/summaryParams/batchPercent', value: 28 }],
        ],
        [
          modelUrl,
          [
            {
              op: 'replace',
              path: '/summaryParams/includePrevious',
              value: false,
            },
          ],
        ],
      ])
    } finally {
      wrapper.unmount()
      api.restore()
    }
  })

  it('shows the stream settings of the selected profile', async () => {
    const parler = {
      ...defaultProps.models[1],
      ttsParams: {
        ...DEFAULT_TTS_PARAMS,
        streamGeneration: true,
        playSteps: 96,
        stride: 8192,
      },
    }
    const api = new MockAdapter(request)
    api
      .onGet(`/model-entries/${parler.id}/chat-params`)
      .reply(200, chatSettings)
    const wrapper = mount(ChatLoadModel, {
      props: { ...defaultProps, models: [defaultProps.models[0], parler] },
      global: { stubs: { Teleport: true } },
    })

    try {
      const button = (label: string) =>
        wrapper.findAll('button').find((item) => item.text() === label)!
      await button('Registered models').trigger('click')
      await wrapper
        .getComponent(VAutocomplete)
        .vm.$emit('update:modelValue', parler.id)
      await button('Model parameters').trigger('click')
      await flushPromises()
      expect(wrapper.get('input[value="true"]').element).toHaveProperty(
        'checked',
        true,
      )
      expect(wrapper.find('input[value="memory"]').exists()).toBe(false)
      const values = wrapper
        .findAllComponents(VNumberInput)
        .filter((input) =>
          ['play_steps', 'stride'].includes(input.props('label') ?? ''),
        )
        .map((input) => input.props('modelValue'))
      expect(values).toEqual([96, 8192])
      expect(api.history.put).toHaveLength(0)
    } finally {
      wrapper.unmount()
      api.restore()
    }
  })

  it('creates, edits, reorders, and removes speech rules for the selected Parler model', async () => {
    const parler = defaultProps.models[1]
    const rulesUrl = `/model-entries/${parler.id}/tts-description-rules`
    const fear = {
      category: 'fear',
      operator: 'GT',
      threshold: 40,
      join: 'AND',
    }
    const api = new MockAdapter(request)
    api
      .onGet(`/model-entries/${parler.id}/chat-params`)
      .reply(200, chatSettings)
    let rules = [
      { description: 'A quiet voice.', emotions: [fear] },
      { description: 'A loud voice.', emotions: [fear] },
    ]
    api.onGet(rulesUrl).reply(() => [200, { rules }])
    api.onPatch(rulesUrl).reply(({ data }) => {
      rules = patchRuleFixture(rules, data)
      return [200, { rules }]
    })
    const wrapper = mount(ChatLoadModel, {
      props: defaultProps,
      global: { stubs: { Teleport: true } },
    })

    try {
      const button = (label: string) =>
        wrapper.findAll('button').find((item) => item.text() === label)!
      await button('Registered models').trigger('click')
      await wrapper
        .getComponent(VAutocomplete)
        .vm.$emit('update:modelValue', parler.id)
      await button('Model parameters').trigger('click')
      await flushPromises()
      await button('Speech description rules').trigger('click')
      await flushPromises()
      const cards = () => wrapper.findAllComponents(OrderedRuleCard)
      await cards()[1].get('button[aria-label="Remove rule"]').trigger('click')
      await flushPromises()
      await cards()[0]
        .get('textarea:not([readonly])')
        .setValue('Elisabeth speaks quietly.')
      await flushPromises()
      expect(api.history.patch).toHaveLength(2)
      await button('Add rule').trigger('click')
      expect(wrapper.text()).toContain('Complete or remove unfinished rules')
      const rule = cards()[1]
      const select = (label: string, index = 0) =>
        rule
          .findAllComponents(VSelect)
          .filter((field) => field.props('label') === label)[index]
      await select('Emotion').vm.$emit('update:modelValue', 'anger')
      await rule.get('input[type="number"]').setValue('20')
      await rule
        .findAll('button')
        .find((item) => item.text() === 'Add emotion condition')!
        .trigger('click')
      await select('Combine').vm.$emit('update:modelValue', 'OR')
      await select('Emotion', 1).vm.$emit('update:modelValue', 'fear')
      await select('Compare', 1).vm.$emit('update:modelValue', 'GTE')
      await rule.findAll('input[type="number"]')[1].setValue('40')
      await rule
        .get('textarea:not([readonly])')
        .setValue('Thomas sounds angry.')
      await flushPromises()
      await rule.get('button[aria-label="Move rule up"]').trigger('click')
      await flushPromises()

      expect(api.history.patch.map(({ url }) => url)).toEqual(
        Array(4).fill(rulesUrl),
      )
      expect(JSON.parse(api.history.patch[3].data)[1]).toEqual({
        op: 'move',
        from: '/rules/1',
        path: '/rules/0',
      })
      expect(rules).toEqual([
        {
          description: 'Thomas sounds angry.',
          emotions: [
            { category: 'anger', operator: 'GT', threshold: 20, join: 'AND' },
            { category: 'fear', operator: 'GTE', threshold: 40, join: 'OR' },
          ],
        },
        { description: 'Elisabeth speaks quietly.', emotions: [fear] },
      ])
      expect(wrapper.emitted('entry-saved')).toBeUndefined()
    } finally {
      wrapper.unmount()
      api.restore()
    }
  })
})

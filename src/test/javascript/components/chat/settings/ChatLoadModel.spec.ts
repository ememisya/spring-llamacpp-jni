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
  VSwitch,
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
      expect((fields[2].element as HTMLInputElement).value).toBe('-1')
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
  const imageEntries = [
    {
      id: 81,
      label: 'Qwen',
      purpose: 'FLUX_ENCODER',
      path: '/qwen.gguf',
      gpuLayers: -1,
    },
    {
      id: 82,
      label: 'Klein',
      purpose: 'FLUX',
      path: '/flux.gguf',
      gpuLayers: -1,
      fluxParams: {
        width: 512,
        height: 512,
        steps: 16,
        shift: 16,
        guidanceScale: 1,
        capacity: 32768,
        strength: 0.75,
        seed: null,
      },
    },
    {
      id: 83,
      label: 'Decoder',
      purpose: 'FLUX_VAE',
      path: '/ae.safetensors',
      gpuLayers: -1,
    },
  ] as const

  it.each(imageEntries)(
    'adds $purpose with GPU offload enabled',
    async (entry) => {
      const api = new MockAdapter(request)
      api.onPost('/model-entries').reply(201, entry)
      const wrapper = mount(ChatLoadModel, {
        props: { models: [], activeModelId: null },
        global: { stubs: { Teleport: true } },
      })
      try {
        await wrapper.get('button').trigger('click')
        const role = wrapper.getComponent(VSelect)
        expect(role.props('items')).toContainEqual(
          expect.objectContaining({ value: entry.purpose }),
        )
        role.vm.$emit('update:modelValue', entry.purpose)
        await nextTick()
        const fields = wrapper.findAll('input[required]')
        await fields[0].setValue(entry.label)
        await fields[1].setValue(entry.path)
        expect(wrapper.text()).toContain(
          entry.purpose === 'FLUX_VAE' ? 'Safetensors path' : 'GGUF path',
        )
        await wrapper.get('form').trigger('submit')
        await flushPromises()
        expect(JSON.parse(api.history.post[0].data)).toEqual({
          label: entry.label,
          purpose: entry.purpose,
          path: entry.path,
          gpuLayers: -1,
        })
      } finally {
        wrapper.unmount()
        api.restore()
      }
    },
  )

  it('saves adapter strength and keeps the upsampler sampler separate from chat', async () => {
    const api = new MockAdapter(request)
    const adapter = {
      id: 84,
      label: 'LoRA',
      purpose: 'FLUX_LORA' as const,
      path: '/lora.safetensors',
      gpuLayers: -1,
      adapterWeight: 1,
    }
    const pup = {
      id: 85,
      label: 'PUP',
      purpose: 'FLUX_PUP' as const,
      path: '/pup.gguf',
      gpuLayers: -1,
    }
    api
      .onPatch('/model-entries/84')
      .reply(200, { ...adapter, adapterWeight: 0.75 })
    api.onGet('/model-entries/85/chat-params').reply(200, {
      ...chatSettings,
      systemMessage: 'Describe the image',
      temperature: 0,
    })
    const wrapper = mount(ChatLoadModel, {
      props: { models: [adapter, pup], activeModelId: null },
      global: { stubs: { Teleport: true } },
    })
    try {
      const button = (title: string) =>
        wrapper.findAll('button').find((b) => b.text() === title)!
      await button('Registered models').trigger('click')
      const select = async (id: number) => {
        wrapper.getComponent(VAutocomplete).vm.$emit('update:modelValue', id)
        await nextTick()
        await button('Model parameters').trigger('click')
        await flushPromises()
      }
      await select(adapter.id)
      const strength = wrapper.getComponent(VNumberInput)
      expect(strength.props('label')).toBe('Adapter weight')
      expect(strength.props('hint')).toContain('1 uses the checkpoint alone')
      strength.vm.$emit('update:modelValue', 0.75)
      await flushPromises()
      expect(JSON.parse(api.history.patch[0].data)).toEqual([
        { op: 'replace', path: '/adapterWeight', value: 0.75 },
      ])
      await select(pup.id)
      expect(wrapper.text()).toMatch(/temperature/i)
      expect(wrapper.text()).not.toMatch(/banned phrases/i)
      expect(wrapper.getComponent(VTextarea).props('modelValue')).toBe(
        'Describe the image',
      )
    } finally {
      wrapper.unmount()
      api.restore()
    }
  })

  it('edits only applicable parameters for each image registration', async () => {
    const api = new MockAdapter(request)
    const [encoder, flux, vae] = imageEntries
    api
      .onGet('/model-entries/81/chat-params')
      .reply(200, { ...chatSettings, contextSize: 4096 })
    api
      .onPatch('/model-entries/81/chat-params')
      .reply(200, { ...chatSettings, contextSize: 320 })
    api
      .onPatch('/model-entries/82')
      .reply(200, { ...flux, fluxParams: { ...flux.fluxParams, seed: 42 } })
    const wrapper = mount(ChatLoadModel, {
      props: { models: [...imageEntries], activeModelId: null },
      global: { stubs: { Teleport: true } },
    })
    try {
      const button = (title: string) =>
        wrapper.findAll('button').find((b) => b.text() === title)!
      await button('Registered models').trigger('click')
      const choose = async (id: number) => {
        wrapper.getComponent(VAutocomplete).vm.$emit('update:modelValue', id)
        await nextTick()
        await button('Model parameters').trigger('click')
        await flushPromises()
        expect(wrapper.text()).not.toMatch(
          /Banned phrases|Temperature|Batch Size/i,
        )
        return wrapper.findAllComponents(VNumberInput)
      }
      const qwenFields = await choose(encoder.id)
      expect(qwenFields.map((input) => input.props('label'))).toEqual([
        'GPU layers',
        'Prompt token limit',
      ])
      qwenFields[1].vm.$emit('update:modelValue', 320)
      await flushPromises()
      const fields = await choose(flux.id)
      expect(fields.map((input) => input.props('label'))).toEqual([
        'GPU layers',
        'Width',
        'Height',
        'Diffusion steps',
        'Schedule shift',
        'Guidance scale (CFG)',
        'RNG Seed',
        'Graph capacity',
      ])
      fields[6].vm.$emit('update:modelValue', 42)
      await flushPromises()
      wrapper.getComponent(VAutocomplete).vm.$emit('update:modelValue', vae.id)
      await nextTick()
      expect(button('Model parameters')).toBeUndefined()
      expect(wrapper.findComponent(VSwitch).exists()).toBe(false)
      expect(api.history.get.map((r) => r.url)).toEqual([
        '/model-entries/81/chat-params',
      ])
      expect(api.history.patch.map((r) => [r.url, JSON.parse(r.data)])).toEqual(
        [
          [
            '/model-entries/81/chat-params',
            [{ op: 'replace', path: '/contextSize', value: 320 }],
          ],
          [
            '/model-entries/82',
            [{ op: 'replace', path: '/fluxParams/seed', value: 42 }],
          ],
        ],
      )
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

  it.each([
    ['POCKET_TTS', 'Pocket TTS'],
    ['QWEN3_TTS', 'Qwen3-TTS'],
  ] as const)(
    'registers mmproj separately and keeps sample controls on %s',
    async (purpose, title) => {
      const model = {
        ...defaultProps.models[1],
        purpose,
        path: '/models/voice.gguf',
        label: title,
        ttsParams: { ...DEFAULT_TTS_PARAMS, concurrentContexts: 1 },
      }
      const api = new MockAdapter(request)
      api
        .onGet(`/model-entries/${model.id}/chat-params`)
        .reply(200, chatSettings)
      const samplePath = `/model-entries/${model.id}/voice-sample`
      api
        .onGet(samplePath)
        .reply(200, { id: 5, name: 'My sample.mp3', mediaType: 'audio/mpeg' })
      api.onGet(samplePath + '/audio').reply(200, 'AQID')
      api.onDelete(samplePath).reply(204)
      api.onPatch(`/model-entries/${model.id}`).reply(200, {
        ...model,
        ttsParams: model.ttsParams,
      })
      const wrapper = mount(ChatLoadModel, {
        props: { ...defaultProps, models: [model] },
        global: { stubs: { Teleport: true } },
      })
      try {
        const button = (label: string) =>
          wrapper.findAll('button').find((item) => item.text() === label)!
        await button('Registered models').trigger('click')
        await wrapper
          .getComponent(VAutocomplete)
          .vm.$emit('update:modelValue', model.id)
        expect(wrapper.getComponent(VSelect).props('items')).toContainEqual({
          title,
          value: purpose,
        })
        expect(wrapper.getComponent(VSelect).props('items')).toContainEqual({
          title: title + ' mmproj',
          value: purpose + '_PROJECTOR',
        })
        expect(wrapper.text()).toContain('Feature Slots under Text-to-Speech')
        await button('Model parameters').trigger('click')
        await flushPromises()
        expect(wrapper.text()).toContain('Maximum audio frames')
        expect(wrapper.text()).toContain('Context count')
        expect(wrapper.text()).toContain('My sample.mp3')
        expect(
          wrapper
            .getComponent({ name: 'TtsModelParams' })
            .find('input[maxlength="4096"]')
            .exists(),
        ).toBe(false)
        await button('Play audio').trigger('click')
        await flushPromises()
        expect(wrapper.get('audio').attributes('src')).toBe(
          'data:audio/mpeg;base64,AQID',
        )
        await button('Remove sample').trigger('click')
        await flushPromises()
        expect(api.history.delete).toHaveLength(0)
        await button('Delete').trigger('click')
        await flushPromises()
        expect(api.history.delete[0].url).toBe(samplePath)
        expect(wrapper.text()).toContain('Upload sample')
        api
          .onPut(samplePath)
          .reply(200, { id: 8, name: 'New.wav', mediaType: 'audio/wav' })
        const input = wrapper.get('input[type="file"]')
        Object.defineProperty(input.element, 'files', {
          value: [
            new File([new Uint8Array([1, 2, 3])], 'New.wav', {
              type: 'audio/wav',
            }),
          ],
        })
        await input.trigger('change')
        await vi.waitFor(() => expect(wrapper.text()).toContain('New.wav'))
        expect(JSON.parse(api.history.put[0].data)).toEqual({
          name: 'New.wav',
          audio: 'AQID',
        })
        expect(wrapper.text()).not.toContain('Speech description rules')
        expect(wrapper.text()).toContain('GPU memory target')
        api
          .onPatch(`/model-entries/${model.id}/chat-params`)
          .reply(200, { ...chatSettings, rngSeed: -1 })
        const seed = wrapper
          .findAllComponents(VNumberInput)
          .find((input) => input.props('label') === 'RNG Seed')!
        expect(seed.props('clearable')).toBe(true)
        await seed.vm.$emit('update:modelValue', null)
        await flushPromises()
        expect(JSON.parse(api.history.patch.at(-1)!.data)).toEqual([
          { op: 'replace', path: '/rngSeed', value: -1 },
        ])
        await wrapper.get('input[value="memory"]').setValue(true)
        await flushPromises()
        expect(JSON.parse(api.history.patch.at(-1)!.data)).toEqual([
          { op: 'replace', path: '/ttsParams/gpuMemoryBudgetMiB', value: 4096 },
        ])
        expect(wrapper.text()).not.toContain('Temperature')
      } finally {
        api.restore()
        wrapper.unmount()
      }
    },
  )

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
        .getComponent({ name: 'TtsModelParams' })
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

  it('discards uncommitted scene edits when switching registrations with identical defaults', async () => {
    const models = [97, 98].map((id) => ({
      ...defaultProps.models[0],
      id,
      purpose: 'SCENE_PROMPT' as const,
      scenePromptParams: {
        systemMessage: '${chatModelSystemMessage}',
        imagePromptGenerationMessage: 'Describe the scene',
      },
    }))
    const wrapper = mount(ChatLoadModel, {
      props: {
        models,
        activeModelId: null,
        readModelParams: async () => chatSettings,
      },
      global: { stubs: { Teleport: true } },
    })
    try {
      wrapper.vm.openParameters(models[0].id)
      await flushPromises()
      const field = wrapper.getComponent(VTextarea).get('textarea')
      field.element.value = 'Unsaved instructions'
      await field.trigger('input')
      wrapper.vm.openParameters(models[1].id)
      await flushPromises()
      expect(
        wrapper.getComponent(VTextarea).get('textarea').element.value,
      ).toBe(models[1].scenePromptParams.systemMessage)
      expect(wrapper.emitted('params-saved')).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('edits both scene instructions with the chat sampler controls', async () => {
    const scene = {
      ...defaultProps.models[0],
      id: 97,
      label: 'Scene',
      purpose: 'SCENE_PROMPT' as const,
      scenePromptParams: {
        systemMessage: '${chatModelSystemMessage}',
        imagePromptGenerationMessage: 'Describe the scene',
      },
    }
    const api = new MockAdapter(request)
    const url = '/model-entries/' + scene.id
    let saved = { ...scene.scenePromptParams }
    api.onPatch(url).reply(({ data }) => {
      const [{ path, value }] = JSON.parse(data)
      saved = { ...saved, [path.split('/').at(-1)]: value }
      return [200, { ...scene, scenePromptParams: saved }]
    })
    const saveModelParams = vi.fn().mockResolvedValue(undefined)
    const wrapper = mount(ChatLoadModel, {
      props: {
        ...defaultProps,
        models: [...defaultProps.models, scene],
        readModelParams: async () => ({
          ...chatSettings,
          systemMessage: 'Separate generic profile',
        }),
        saveModelParams,
      },
      global: { stubs: { Teleport: true } },
    })
    try {
      wrapper.vm.openParameters(scene.id)
      await flushPromises()
      const [system, instruction] = wrapper.findAllComponents(VTextarea)
      expect(system.props('label')).toBe('Scene prompt system message')
      expect(system.get('textarea').element.value).toBe(
        '${chatModelSystemMessage}',
      )
      expect(system.props('hint')).toContain('${chatModelSystemMessage}')
      expect(instruction.props('label')).toBe('Image prompt generation message')
      expect(instruction.get('textarea').element.value).toBe(
        'Describe the scene',
      )
      expect(wrapper.text()).toMatch(/temperature/i)
      await system.get('textarea').setValue('Only return the caption')
      await flushPromises()
      await instruction.get('textarea').setValue('Describe the landscape')
      await flushPromises()
      expect(
        api.history.patch.map(({ url, data }) => [url, JSON.parse(data)]),
      ).toEqual([
        [
          url,
          [
            {
              op: 'replace',
              path: '/scenePromptParams/systemMessage',
              value: 'Only return the caption',
            },
          ],
        ],
        [
          url,
          [
            {
              op: 'replace',
              path: '/scenePromptParams/imagePromptGenerationMessage',
              value: 'Describe the landscape',
            },
          ],
        ],
      ])
      expect(saveModelParams).not.toHaveBeenCalled()
      expect(system.get('textarea').element.value).toBe(
        'Only return the caption',
      )
      expect(instruction.get('textarea').element.value).toBe(
        'Describe the landscape',
      )
      const temperature = wrapper
        .findAllComponents(VNumberInput)
        .find((field) => field.props('label') === 'Temperature')!
      temperature.vm.$emit('update:modelValue', 0.27)
      await flushPromises()
      expect(saveModelParams.mock.calls).toEqual([
        [scene.id, { temperature: 0.27 }],
      ])
      expect(api.history.patch).toHaveLength(2)
    } finally {
      wrapper.unmount()
      api.restore()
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

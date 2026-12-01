import { flushPromises, mount } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import ChatLoadModel from '@/components/chat/settings/ChatLoadModel.vue'
import * as catalogApi from '@/api/model-entry'
import { VAutocomplete, VNumberInput } from 'vuetify/components'
import MockAdapter from 'axios-mock-adapter'
import request from '@/utils/request'
import { store } from '@/store'

describe('ChatLoadModel.vue', () => {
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

  it('emits model-selected with the stored model ID when button is clicked', async () => {
    const wrapper = mount(ChatLoadModel, {
      props: defaultProps,
      global: {
        mocks: {
          $t: (msg: string) => msg,
        },
      },
    })

    const load = wrapper
      .findAll('button')
      .find((button) => button.text() === 'Load')
    await load?.trigger('click')

    expect(wrapper.emitted('model-selected')).toBeTruthy()
    expect(wrapper.emitted('model-selected')?.[0]).toEqual([42])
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
  it('edits the GPU layers of a registered speech model', async () => {
    const parler = defaultProps.models[1]
    const updated = { ...parler, gpuLayers: 24 }
    const api = new MockAdapter(request)
    api.onPut(`/model-entries/${parler.id}`).reply(200, updated)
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
      await wrapper.get('input[type="number"]').setValue('24')
      await wrapper.get('form').trigger('submit')
      await flushPromises()

      const { id, ...settings } = updated
      expect(api.history.put).toHaveLength(1)
      expect(api.history.put[0].url).toBe(`/model-entries/${id}`)
      expect(JSON.parse(api.history.put[0].data)).toEqual(settings)
      expect(wrapper.emitted('entry-saved')).toEqual([[updated]])
    } finally {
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

      await button('Cancel')?.trigger('click')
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
    const parler = defaultProps.models[1]
    const paramsUrl = `/model-entries/${parler.id}/chat-params`
    const settings = {
      ...store.getters.chatSettings,
      contextSize: 4096,
      temperature: 1,
      ttsDescription: 'A quiet voice.',
    }
    const api = new MockAdapter(request)
    api.onGet(paramsUrl).reply(200, settings)
    api.onPut(paramsUrl).reply((request) => [200, JSON.parse(request.data)])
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
      expect(api.history.put).toHaveLength(0)
      await context.trigger('change')
      await flushPromises()

      const description = wrapper.get('textarea:not([readonly])')
      description.element.value = ''
      await description.trigger('input')
      expect(api.history.put).toHaveLength(1)
      await description.trigger('change')
      await flushPromises()
      expect(api.history.put.map(({ url }) => url)).toEqual([
        paramsUrl,
        paramsUrl,
      ])
      expect(JSON.parse(api.history.put[1].data)).toMatchObject({
        contextSize: 2048,
        ttsDescription: '',
      })
      expect(wrapper.emitted('entry-saved')).toBeUndefined()
    } finally {
      wrapper.unmount()
      api.restore()
    }
  })
})

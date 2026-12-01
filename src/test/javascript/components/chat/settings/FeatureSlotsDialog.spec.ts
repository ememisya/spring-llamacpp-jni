import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { VSelect } from 'vuetify/components'
import FeatureSlotsDialog from '@/components/chat/settings/FeatureSlotsDialog.vue'
import * as catalogApi from '@/api/model-entry'
import type { ModelEntry } from '@/types'

it('chooses between registered Parler models and clears an optional stage', async () => {
  const bert: ModelEntry = {
    id: 5,
    label: 'BERT',
    path: '/bert.gguf',
    gpuLayers: 0,
    purpose: 'BERT_ENCODER',
  }
  const parler: ModelEntry = {
    id: 8,
    label: 'Parler',
    path: '/parler.gguf',
    gpuLayers: 0,
    purpose: 'TTS',
  }
  const alternate: ModelEntry = { ...parler, id: 12, label: 'Alternate Parler' }
  const expected = {
    bertModelId: null,
    t5ModelId: null,
    ttsModelId: alternate.id,
  }
  const getFlow = vi.spyOn(catalogApi, 'getFeatureSlots').mockResolvedValue({
    bertModelId: bert.id,
    t5ModelId: null,
    ttsModelId: parler.id,
  })
  const saveFlow = vi
    .spyOn(catalogApi, 'putFeatureSlots')
    .mockResolvedValue(expected)
  const wrapper = mount(FeatureSlotsDialog, {
    props: { models: [bert, parler, alternate] },
    global: { stubs: { Teleport: true } },
  })

  try {
    await wrapper.get('button').trigger('click')
    await flushPromises()
    const [bertSelect, t5Select, ttsSelect] = wrapper.findAllComponents(VSelect)
    expect(bertSelect.props('items')).toEqual([bert])
    expect(t5Select.props('items')).toEqual([])
    expect(ttsSelect.props('items')).toEqual([parler, alternate])
    expect(ttsSelect.props('modelValue')).toBe(parler.id)

    await bertSelect.vm.$emit('update:modelValue', null)
    await ttsSelect.vm.$emit('update:modelValue', alternate.id)
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(saveFlow).toHaveBeenCalledWith(expected)
    expect(wrapper.emitted('slots-saved')).toEqual([[expected]])
  } finally {
    wrapper.unmount()
    getFlow.mockRestore()
    saveFlow.mockRestore()
  }
})

import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import {
  VAlert,
  VBtn,
  VBtnToggle,
  VDialog,
  VSelect,
  VTab,
} from 'vuetify/components'
import FeatureSlotsDialog from '@/components/chat/settings/FeatureSlotsDialog.vue'
import * as slotsApi from '@/api/feature-slots'
import * as catalogApi from '@/api/model-entry'
import type { PatchOperation } from '@/model/patch-operation'
import type { FeatureSlots, ModelEntry } from '@/domain'

it('saves speech modules and shows engine-specific load orders inside Text-to-Speech', async () => {
  const bert: ModelEntry = {
    id: 5,
    label: 'BERT',
    path: '/bert.gguf',
    gpuLayers: 0,
    purpose: 'BERT_ENCODER',
  }
  const t5: ModelEntry = { ...bert, id: 7, label: 'T5', purpose: 'T5_ENCODER' }
  const parler: ModelEntry = {
    id: 8,
    label: 'Parler',
    path: '/parler.gguf',
    gpuLayers: 0,
    purpose: 'TTS',
  }
  const alternate: ModelEntry = { ...parler, id: 12, label: 'Alternate Parler' }
  const pocket: ModelEntry = {
    ...parler,
    id: 13,
    label: 'Pocket',
    purpose: 'POCKET_TTS',
  }
  const qwen: ModelEntry = {
    ...parler,
    id: 42,
    label: 'Qwen3-TTS',
    purpose: 'QWEN3_TTS',
  }
  const pocketProjector: ModelEntry = {
    ...pocket,
    id: 43,
    label: 'Pocket encoder',
    purpose: 'POCKET_TTS_PROJECTOR',
  }
  const qwenProjector: ModelEntry = {
    ...qwen,
    id: 44,
    label: 'Qwen encoder',
    purpose: 'QWEN3_TTS_PROJECTOR',
  }
  const summary: ModelEntry = {
    ...parler,
    id: 17,
    label: 'Summarizer',
    purpose: 'SUMMARY',
  }
  const encoder: ModelEntry = {
    ...bert,
    id: 18,
    label: 'Qwen',
    purpose: 'FLUX_ENCODER',
  }
  const flux: ModelEntry = { ...bert, id: 19, label: 'Klein', purpose: 'FLUX' }
  const vae: ModelEntry = {
    ...bert,
    id: 20,
    label: 'Decoder',
    path: '/ae.safetensors',
    purpose: 'FLUX_VAE',
  }
  const scene: ModelEntry = {
    ...bert,
    id: 21,
    label: 'Scene',
    purpose: 'SCENE_PROMPT',
  }
  const pup: ModelEntry = {
    ...bert,
    id: 22,
    label: 'Expand',
    purpose: 'FLUX_PUP',
  }
  const expected = {
    bertModelId: null,
    t5ModelId: t5.id,
    pocketTtsProjectorId: null,
    qwen3TtsProjectorId: qwenProjector.id,
    ttsModelId: alternate.id,
    encoderScope: 'PER_RESPONSE',
    ttsScope: 'PER_SENTENCE',
    loadOrder: 'ENCODERS_FIRST',
    fluxEncoderId: encoder.id,
    fluxModelId: flux.id,
    fluxVaeId: vae.id,
    fluxClipId: null,
    flux1VaeId: null,
    fluxT5Id: null,
    fluxMistralId: null,
    fluxQwenId: null,
    scenePromptModelId: scene.id,
    fluxPupId: pup.id,
    fluxLoraId: null,
    summaryModelId: summary.id,
  } as const
  let slots: FeatureSlots = {
    bertModelId: bert.id,
    t5ModelId: t5.id,
    pocketTtsProjectorId: null,
    qwen3TtsProjectorId: qwenProjector.id,
    ttsModelId: parler.id,
    encoderScope: 'PER_SENTENCE',
    ttsScope: 'PER_RESPONSE',
    loadOrder: 'SEQUENTIAL',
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
    summaryModelId: null,
  }
  const getFlow = vi
    .spyOn(slotsApi, 'getFeatureSlots')
    .mockImplementation(async () => slots)
  const saveFlow = vi
    .spyOn(slotsApi, 'patchFeatureSlots')
    .mockImplementation(async (operations: PatchOperation[]) => {
      slots = {
        ...slots,
        ...Object.fromEntries(
          operations.map(({ path, value }) => [path.slice(1), value]),
        ),
      }
      return slots
    })
  const readRules = vi
    .spyOn(catalogApi, 'getTtsDescriptionRules')
    .mockResolvedValueOnce({
      rules: [{ description: 'A steady voice.', emotions: [] }],
    })
    .mockResolvedValue({ rules: [] })
  const wrapper = mount(FeatureSlotsDialog, {
    props: {
      models: [
        bert,
        t5,
        parler,
        alternate,
        pocket,
        qwen,
        pocketProjector,
        qwenProjector,
        summary,
        encoder,
        flux,
        vae,
        scene,
        pup,
      ],
    },
    global: { stubs: { Teleport: true } },
  })

  try {
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.findAllComponents(VTab)).toHaveLength(0)
    const orderButton = wrapper.get('.v-expansion-panel-title')
    expect(orderButton.text()).toContain('Model load order')
    expect(orderButton.attributes('aria-expanded')).toBe('false')
    expect(orderButton.element.closest('.v-card')?.textContent).toContain(
      'Text-to-Speech',
    )
    expect(wrapper.find('input[value="SEQUENTIAL"]').exists()).toBe(false)
    const [bertSelect, t5Select, ttsSelect, summarySelect] =
      wrapper.findAllComponents(VSelect)
    expect(bertSelect.props('items')).toEqual([bert])
    expect(t5Select.props('items')).toEqual([t5])
    expect(ttsSelect.props('items')).toEqual([parler, alternate, pocket, qwen])
    expect(ttsSelect.props('modelValue')).toBe(parler.id)
    expect(summarySelect.props('items')).toEqual([summary])
    expect(wrapper.text()).toContain(
      'average GoEmotion scores across sentences',
    )

    await bertSelect.vm.$emit('update:modelValue', null)
    await flushPromises()
    await ttsSelect.vm.$emit('update:modelValue', alternate.id)
    await flushPromises()
    const [emotionScope, speechScope] = wrapper.findAllComponents(VBtnToggle)
    expect(emotionScope.attributes('aria-label')).toBe('GoEmotion')
    expect(speechScope.attributes('aria-label')).toBe('Text-to-Speech')
    expect(emotionScope.props('modelValue')).toBe('PER_SENTENCE')
    expect(speechScope.props('modelValue')).toBe('PER_RESPONSE')
    await emotionScope.findAllComponents(VBtn)[1].trigger('click')
    await flushPromises()
    expect(speechScope.props('modelValue')).toBe('PER_RESPONSE')
    await speechScope.findAllComponents(VBtn)[0].trigger('click')
    await flushPromises()
    expect(readRules).toHaveBeenLastCalledWith(alternate.id)
    expect(wrapper.getComponent(VAlert).text()).toContain(
      'no Speech Description Rules',
    )
    await summarySelect.vm.$emit('update:modelValue', summary.id)
    await flushPromises()
    expect(wrapper.emitted('summary-selected')).toEqual([[summary.id]])
    const imageSelectors = wrapper.findAllComponents(VSelect).slice(4)
    for (const [index, entry] of [encoder, flux, vae, scene, pup].entries()) {
      expect(imageSelectors[index].props('items')).toEqual([entry])
      imageSelectors[index].vm.$emit('update:modelValue', entry.id)
      await flushPromises()
    }
    const [, , , sceneSelect, pupSelect] = imageSelectors
    for (const control of [sceneSelect, pupSelect]) {
      expect(control.props('clearable')).toBe(true)
      expect(control.props('hint')).toContain('Draw Scene')
    }
    pupSelect.vm.$emit('update:modelValue', null)
    await flushPromises()
    expect(slots).toMatchObject({
      scenePromptModelId: scene.id,
      fluxPupId: null,
    })
    pupSelect.vm.$emit('update:modelValue', pup.id)
    await flushPromises()
    await orderButton.trigger('click')
    expect(orderButton.attributes('aria-expanded')).toBe('true')
    expect(
      wrapper.get<HTMLInputElement>('input[value="SEQUENTIAL"]').element
        .checked,
    ).toBe(true)
    await wrapper.get('input[value="ENCODERS_FIRST"]').setValue(true)
    await flushPromises()
    expect(saveFlow.mock.calls).toEqual([
      [[{ op: 'replace', path: '/bertModelId', value: null }]],
      [[{ op: 'replace', path: '/ttsModelId', value: alternate.id }]],
      [[{ op: 'replace', path: '/encoderScope', value: 'PER_RESPONSE' }]],
      [[{ op: 'replace', path: '/ttsScope', value: 'PER_SENTENCE' }]],
      [[{ op: 'replace', path: '/summaryModelId', value: summary.id }]],
      [[{ op: 'replace', path: '/fluxEncoderId', value: encoder.id }]],
      [[{ op: 'replace', path: '/fluxModelId', value: flux.id }]],
      [[{ op: 'replace', path: '/fluxVaeId', value: vae.id }]],
      [[{ op: 'replace', path: '/scenePromptModelId', value: scene.id }]],
      [[{ op: 'replace', path: '/fluxPupId', value: pup.id }]],
      [[{ op: 'replace', path: '/fluxPupId', value: null }]],
      [[{ op: 'replace', path: '/fluxPupId', value: pup.id }]],
      [[{ op: 'replace', path: '/loadOrder', value: 'ENCODERS_FIRST' }]],
    ])
    expect(slots).toEqual(expected)
    await ttsSelect.vm.$emit('update:modelValue', pocket.id)
    await flushPromises()
    expect(slots.ttsModelId).toBe(pocket.id)
    expect(readRules).not.toHaveBeenCalledWith(pocket.id)
    expect(wrapper.text()).not.toContain('no Speech Description Rules')
    expect(
      wrapper
        .findAllComponents(VSelect)
        .some((select) => select.props('label') === 'T5 text encoder'),
    ).toBe(false)
    const projector = wrapper.findAllComponents(VSelect)[1]
    expect(projector.props('label')).toBe('Pocket TTS mmproj')
    expect(projector.props('items')).toEqual([pocketProjector])
    expect(projector.props('clearable')).toBe(false)
    expect(projector.props('errorMessages')).toContain('matching mmproj')
    expect(wrapper.find('input[value="ENCODERS_FIRST"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('mmproj + TTS')
    expect(
      wrapper.get<HTMLInputElement>('input[value="SEQUENTIAL"]').element
        .checked,
    ).toBe(true)
    await projector.vm.$emit('update:modelValue', pocketProjector.id)
    await flushPromises()
    expect(slots.pocketTtsProjectorId).toBe(pocketProjector.id)
    await wrapper.get('input[value="CONCURRENT"]').setValue(true)
    await flushPromises()
    expect(slots.loadOrder).toBe('CONCURRENT')
    await ttsSelect.vm.$emit('update:modelValue', qwen.id)
    await flushPromises()
    const encoderSelect = wrapper.findAllComponents(VSelect)[1]
    expect(encoderSelect.props('items')).toEqual([qwenProjector])
    expect(encoderSelect.props('modelValue')).toBe(qwenProjector.id)
    await wrapper.get('input[value="SEQUENTIAL"]').setValue(true)
    await flushPromises()
    expect(slots.loadOrder).toBe('SEQUENTIAL')
    expect(slots.pocketTtsProjectorId).toBe(pocketProjector.id)
    // Preserve the encoder selection for switching back to Parler.
    expect(slots.t5ModelId).toBe(t5.id)
    await orderButton.trigger('click')
    expect(orderButton.attributes('aria-expanded')).toBe('false')
    expect(slots.loadOrder).toBe('SEQUENTIAL')
    await wrapper
      .findAll('button')
      .find((button) => button.text() === 'Done')!
      .trigger('click')
    expect(wrapper.getComponent(VDialog).props('modelValue')).toBe(false)
  } finally {
    wrapper.unmount()
    getFlow.mockRestore()
    saveFlow.mockRestore()
    readRules.mockRestore()
  }
})

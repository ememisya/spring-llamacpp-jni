import { flushPromises, mount } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import { snackbarState } from '@/composables/useSnackbar'
import ChatInput from '@/components/chat/ChatInput.vue'
import {
  availableTransformer,
  imageModelId,
  imageStagesFor,
  TRANSFORMERS,
} from '@/types/image'
import type { FeatureSlots, ModelEntry } from '@/domain'

const slots: FeatureSlots = {
  bertModelId: null,
  t5ModelId: null,
  ttsModelId: null,
  summaryModelId: null,
  encoderScope: 'PER_RESPONSE',
  ttsScope: 'PER_SENTENCE',
  loadOrder: 'SEQUENTIAL',
  fluxModelId: 1,
  fluxClipId: 2,
  fluxT5Id: 3,
  flux1VaeId: 4,
  fluxMistralId: 5,
  fluxQwenId: 8,
  fluxVaeId: 6,
  fluxEncoderId: 7,
  scenePromptModelId: null,
  fluxPupId: null,
  fluxLoraId: null,
  pocketTtsProjectorId: null,
  qwen3TtsProjectorId: null,
}
function entry(id: number, purpose: ModelEntry['purpose']): ModelEntry {
  return {
    id,
    purpose,
    label: purpose,
    path: purpose,
    gpuLayers: -1,
  }
}
describe('Image pipeline selection', () => {
  it.each(TRANSFORMERS)(
    'offers both optional prompt slots for %s',
    (purpose) => {
      const stages = imageStagesFor(purpose)
      expect(
        stages.filter(({ field }) => field === 'fluxModelId'),
      ).toHaveLength(1)
      expect(
        stages.filter(({ optional }) => optional).map(({ field }) => field),
      ).toEqual(expect.arrayContaining(['scenePromptModelId', 'fluxPupId']))
    },
  )

  it.each([
    [
      entry(1, 'FLUX_1'),
      entry(2, 'FLUX_CLIP'),
      entry(3, 'FLUX_T5'),
      entry(4, 'FLUX_1_VAE'),
    ],
    [entry(1, 'FLUX_2'), entry(5, 'FLUX_MISTRAL'), entry(6, 'FLUX_VAE')],
    [entry(1, 'FLUX_2_KLEIN'), entry(8, 'FLUX_QWEN'), entry(6, 'FLUX_VAE')],
    [
      entry(1, 'FLUX_2_KLEIN_BASE'),
      entry(8, 'FLUX_QWEN'),
      entry(6, 'FLUX_VAE'),
    ],
    [
      entry(1, 'FLUX_3_KLEIN_BASE'),
      entry(7, 'FLUX_ENCODER'),
      entry(6, 'FLUX_VAE'),
    ],
    [entry(1, 'FLUX'), entry(7, 'FLUX_ENCODER'), entry(6, 'FLUX_VAE')],
  ])(
    'requires just the matching encoder and VAE assignments for $purpose',
    (...models) => {
      expect(availableTransformer(models, slots)).toBe(models[0].purpose)
      const withPrompts = [
        ...models,
        entry(9, 'SCENE_PROMPT'),
        entry(10, 'FLUX_PUP'),
      ]
      const assigned = { ...slots, scenePromptModelId: 9, fluxPupId: 10 }
      expect(availableTransformer(withPrompts, assigned)).toBe(
        models[0].purpose,
      )
      for (const model of models) {
        expect(
          availableTransformer(
            withPrompts.filter((item) => item !== model),
            assigned,
          ),
        ).toBeNull()
      }
      expect(
        availableTransformer(models, { ...slots, fluxModelId: null }),
      ).toBeNull()
    },
  )

  it('only enables Draw Scene with a transcript and a ready image pipeline', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, scenePrompt: true },
    })
    const draw = wrapper.get('.draw-scene')
    expect(draw.text()).toBe('Draw Scene')
    expect(draw.attributes('disabled')).toBeDefined()
    await wrapper.setProps({ transformer: 'FLUX_1' })
    expect(draw.attributes('disabled')).toBeDefined()
    await wrapper.setProps({ hasScene: true, image: true })
    await draw.trigger('click')
    expect(wrapper.emitted('draw-scene')).toHaveLength(1)
    await wrapper.setProps({ transformer: null })
    expect(draw.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('only resolves an older image label when it identifies one transformer', () => {
    const model = entry(1, 'FLUX')
    const details = {
      prompt: 'Sky',
      model: model.label,
      purpose: model.purpose,
    }
    expect(imageModelId(details, [model])).toBe(1)
    expect(imageModelId(details, [model, entry(2, 'FLUX')])).toBeUndefined()
    expect(imageModelId({ ...details, modelId: 2 }, [model])).toBeUndefined()
  })

  it('keeps all recreated references until the user selects one for FLUX.1', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, transformer: 'FLUX_1', image: true },
    })
    await wrapper.vm.recreate(
      { prompt: 'Lake', negativePrompt: 'Fog', purpose: 'FLUX_3_KLEIN_BASE' },
      ['first', 'second'],
    )
    expect(wrapper.findAll('.preview img')).toHaveLength(2)
    const prompt = wrapper.get('input[type="text"]')
    await prompt.trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('send-message')).toBeUndefined()
    await wrapper.get('.preview button').trigger('click')
    expect(wrapper.find('.v-alert').exists()).toBe(false)
    await prompt.trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('send-message')).toEqual([
      [{ prompt: 'Lake', references: ['second'], imageToImage: false }],
    ])
  })

  it.each([
    ['FLUX_2_KLEIN', 4],
    ['FLUX_2_KLEIN_BASE', 4],
    ['FLUX_2', 10],
    ['FLUX', 10],
    ['FLUX_3_KLEIN_BASE', 10],
  ] as const)(
    'limits %s to %i ordered references',
    async (transformer, limit) => {
      const wrapper = mount(ChatInput, {
        props: { disabled: false, transformer, image: true },
      })
      const refs = Array.from({ length: limit }, (_, i) => 'ref-' + i)
      const picker = wrapper.get('input[type="file"]')
      expect(picker.attributes('multiple')).toBeDefined()
      const button = wrapper.get('.attach-image')
      expect(button.text()).toBe(`0/${limit}`)
      Object.defineProperty(picker.element, 'files', {
        value: Array(limit + 1).fill(
          new File(['a'], 'sky.png', { type: 'image/png' }),
        ),
      })
      await picker.trigger('change')
      expect(wrapper.get('.v-alert').text()).toContain(`up to ${limit}`)
      expect(wrapper.findAll('.preview')).toHaveLength(0)
      await wrapper.vm.recreate({ prompt: 'Sky' }, [...refs, 'extra'])
      const prompt = wrapper.findAll('input[type="text"]').at(-1)!
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toBeUndefined()
      await wrapper.findAll('.preview button').at(-1)!.trigger('click')
      expect(button.text()).toBe(`${limit}/${limit}`)
      expect(button.attributes('disabled')).toBeDefined()
      expect(wrapper.text().includes('recommends 6')).toBe(
        transformer === 'FLUX_2',
      )
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toEqual([
        [
          {
            prompt: 'Sky',
            references: refs,
            ...(!transformer.startsWith('FLUX_2')
              ? {}
              : { imageToImage: false }),
          },
        ],
      ])
      wrapper.unmount()
    },
  )

  it.each(['FLUX_1', 'FLUX_2', 'FLUX_2_KLEIN', 'FLUX_2_KLEIN_BASE'] as const)(
    'defaults to reference and lets the same attachment initialize %s',
    async (transformer) => {
      const wrapper = mount(ChatInput, {
        props: { disabled: false, transformer, image: true },
      })
      const prompt = wrapper.findAll('input[type="text"]').at(-1)!
      const [reference, initial] = wrapper.findAll('.attachment-mode button')
      const picker = wrapper.get('input[type="file"]')
      expect(reference.attributes('aria-pressed')).toBe('true')
      await initial.trigger('click')
      expect(picker.attributes('multiple')).toBeUndefined()
      await prompt.setValue('Lake')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toBeUndefined()
      expect(wrapper.get('.v-alert').text()).toContain(
        'Attach one starting image',
      )
      await wrapper.vm.recreate({ prompt: 'Lake', imageToImage: false }, [
        'same',
      ])
      expect(reference.attributes('aria-pressed')).toBe('true')
      expect(wrapper.get('.attach-image').attributes('aria-label')).toContain(
        'reference',
      )
      await initial.trigger('click')
      expect(initial.attributes('aria-pressed')).toBe('true')
      expect(wrapper.get('.attach-image').text()).toBe('1/1')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')?.at(-1)).toEqual([
        { prompt: 'Lake', references: ['same'], imageToImage: true },
      ])
      expect(reference.attributes('aria-pressed')).toBe('true')
      await wrapper.vm.recreate({ prompt: 'Lake', imageToImage: true }, [
        'same',
      ])
      expect(initial.attributes('aria-pressed')).toBe('true')
      await reference.trigger('click')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')?.at(-1)).toEqual([
        { prompt: 'Lake', references: ['same'], imageToImage: false },
      ])
      await wrapper.setProps({ transformer: 'FLUX' })
      await wrapper.vm.recreate({ prompt: 'Lake', imageToImage: true }, [
        'same',
      ])
      expect(wrapper.find('.attachment-mode').exists()).toBe(false)
      await wrapper
        .get('input[type="text"]')
        .trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')?.at(-1)).toEqual([
        { prompt: 'Lake', references: ['same'] },
      ])
      wrapper.unmount()
    },
  )

  it('prevents switching multiple references to image-to-image without discarding them', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, transformer: 'FLUX_2_KLEIN', image: true },
    })
    await wrapper.vm.recreate({ prompt: 'Lake' }, ['first', 'second'])
    const initial = wrapper.findAll('.attachment-mode button')[1]
    expect(initial.attributes('disabled')).toBeDefined()
    await wrapper.get('.preview button').trigger('click')
    expect(initial.attributes('disabled')).toBeUndefined()
    expect(initial.attributes('aria-pressed')).toBe('false')
    wrapper.unmount()
  })

  it('inserts a clicked reference at the caret and keeps attachment order on send', async () => {
    const wrapper = mount(ChatInput, {
      attachTo: document.body,
      props: { disabled: false, transformer: 'FLUX_2_KLEIN', image: true },
    })
    try {
      await wrapper.vm.recreate({ prompt: 'Use  as the backdrop.' }, [
        'one',
        'two',
      ])
      expect(wrapper.findAll('.preview span').map((el) => el.text())).toContain(
        '@image2',
      )
      const prompt = wrapper.get<HTMLInputElement>('input[type="text"]')
      prompt.element.value = 'Use @ as the backdrop.'
      prompt.element.setSelectionRange(5, 5)
      await prompt.trigger('input')
      await flushPromises()
      const options =
        document.querySelectorAll<HTMLButtonElement>('[role="option"]')
      expect(options).toHaveLength(2)
      expect(options[1]!.querySelector('img')?.src).toContain('base64,two')
      options[1]!.click()
      await flushPromises()
      expect(prompt.element.value).toBe('Use @image2 as the backdrop.')
      expect(prompt.element.selectionStart).toBe('Use @image2'.length)
      expect(document.activeElement).toBe(prompt.element)
      expect(document.querySelector('[role="listbox"]')).toBeNull()
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toEqual([
        [
          {
            prompt: 'Use @image2 as the backdrop.',
            references: ['one', 'two'],
            imageToImage: false,
          },
        ],
      ])
    } finally {
      wrapper.unmount()
    }
  })

  it('uses keyboard selection in both prompts without sending while the list is open', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, transformer: 'FLUX_3_KLEIN_BASE', image: true },
    })
    try {
      await wrapper.vm.recreate({ prompt: '' }, ['a', 'b', 'c'])
      const prompt = wrapper
        .findAll<HTMLInputElement>('input[type="text"]')
        .at(-1)!
      const negative = wrapper.get<HTMLInputElement>('.negative-prompt input')
      await prompt.setValue('The boat from @')
      await prompt.trigger('keydown', { key: 'ArrowDown' })
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toBeUndefined()
      expect(prompt.element.value).toBe('The boat from @image2 ')
      await negative.setValue('Fog from @3')
      await negative.trigger('keydown', { key: 'Tab' })
      expect(negative.element.value).toBe('Fog from @image3 ')
      await wrapper.get('.preview button').trigger('click')
      expect(prompt.element.value).toBe('The boat from @image1 ')
      expect(negative.element.value).toBe('Fog from @image2 ')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toEqual([
        [
          {
            prompt: 'The boat from @image1',
            negativePrompt: 'Fog from @image2',
            references: ['b', 'c'],
          },
        ],
      ])
    } finally {
      wrapper.unmount()
    }
  })

  it('flags removed references instead of assigning their mentions to another image', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, transformer: 'FLUX', image: true },
    })
    await wrapper.vm.recreate({ prompt: 'Copy @image1 to @image2' }, ['a', 'b'])
    const prompt = wrapper.get<HTMLInputElement>('input[type="text"]')
    await wrapper.get('.preview button').trigger('click')
    expect(prompt.element.value).toBe('Copy @image? to @image1')
    expect(wrapper.find('.v-alert').exists()).toBe(false)
    expect(snackbarState.message).toBe('@image1 reference removed from prompt.')
    await prompt.trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('send-message')).toBeUndefined()
    expect(wrapper.find('.v-alert').exists()).toBe(false)
    expect(snackbarState.message).toContain('@image?')
    prompt.element.setSelectionRange(8, 8)
    await prompt.trigger('click')
    await prompt.trigger('keydown', { key: 'Enter' })
    expect(prompt.element.value).toBe('Copy @image1 to @image1')
    expect(wrapper.find('.v-alert').exists()).toBe(false)
    await prompt.setValue('Use @image10.')
    await prompt.trigger('keydown', { key: 'Enter' })
    expect(snackbarState.message).toContain('@image10')
    await prompt.setValue('Use @image1.')
    await prompt.trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('send-message')).toHaveLength(1)
    wrapper.unmount()
  })

  it('dismisses a mention and leaves email, text mode and initial images alone', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, transformer: 'FLUX_2', image: true },
    })
    try {
      const prompt = wrapper.get<HTMLInputElement>('input[type="text"]')
      await prompt.setValue('@')
      expect(prompt.attributes('aria-expanded')).toBeUndefined()
      await wrapper.vm.recreate({ prompt: '' }, ['one'])
      await prompt.setValue('person@image1.example')
      expect(prompt.attributes('aria-expanded')).toBe('false')
      await prompt.setValue('Use @')
      expect(prompt.attributes('aria-expanded')).toBe('true')
      await prompt.trigger('keydown', { key: 'Escape' })
      expect(prompt.attributes('aria-expanded')).toBe('false')
      await wrapper.findAll('.attachment-mode button')[1]!.trigger('click')
      await prompt.setValue('Edit @')
      expect(prompt.attributes('aria-expanded')).toBeUndefined()
      await wrapper.setProps({ image: false })
      await prompt.setValue('Hello @')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toEqual([['Hello @']])
    } finally {
      wrapper.unmount()
    }
  })

  it('previews ordered attachments and sends the remaining reference with the prompt', async () => {
    const wrapper = mount(ChatInput, {
      props: { disabled: false, transformer: 'FLUX', image: true },
    })
    const picker = wrapper.get('input[type="file"]')
    const file = new File(['png'], 'sky.png', { type: 'image/png' })
    vi.stubGlobal(
      'createImageBitmap',
      vi.fn().mockResolvedValue({ width: 32, height: 32, close: vi.fn() }),
    )
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({
      fillRect: vi.fn(),
      drawImage: vi.fn(),
    } as unknown as CanvasRenderingContext2D)
    vi.spyOn(HTMLCanvasElement.prototype, 'toDataURL')
      .mockReturnValueOnce('data:image/jpeg;base64,first')
      .mockReturnValueOnce('data:image/jpeg;base64,second')
      .mockReturnValueOnce('data:image/jpeg;base64,initial')
    try {
      const select = async (count: number) => {
        Object.defineProperty(picker.element, 'files', {
          configurable: true,
          value: Array(count).fill(file),
        })
        await picker.trigger('change')
        await flushPromises()
      }
      await select(11)
      expect(wrapper.findAll('img')).toHaveLength(0)
      await select(2)
      expect(wrapper.findAll('img')).toHaveLength(2)
      await wrapper.get('.preview button').trigger('click')
      const prompt = wrapper.get('input[type="text"]')
      await prompt.setValue('A sunny sky')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')).toEqual([
        [{ prompt: 'A sunny sky', references: ['second'] }],
      ])
      expect(wrapper.findAll('img')).toHaveLength(0)
      await wrapper.setProps({ transformer: 'FLUX_1' })
      expect(picker.attributes('multiple')).toBeUndefined()
      await select(2)
      expect(wrapper.findAll('img')).toHaveLength(0)
      await wrapper.setProps({ transformer: 'FLUX_2_KLEIN_BASE' })
      await select(1)
      expect(wrapper.findAll('img')).toHaveLength(1)
      const negative = wrapper.get('.negative-prompt input')
      await negative.setValue('clouds')
      await prompt.setValue('Blue')
      await prompt.trigger('keydown', { key: 'Enter' })
      expect(wrapper.emitted('send-message')?.at(-1)).toEqual([
        {
          prompt: 'Blue',
          references: ['initial'],
          negativePrompt: 'clouds',
          imageToImage: false,
        },
      ])
      await wrapper.setProps({ transformer: 'FLUX_3_KLEIN_BASE' })
      expect(picker.attributes('multiple')).toBeDefined()
      expect(wrapper.find('.negative-prompt').exists()).toBe(true)
      await wrapper.setProps({ transformer: 'FLUX_1' })
      expect(wrapper.find('.negative-prompt').exists()).toBe(false)
      expect(picker.attributes('multiple')).toBeUndefined()
    } finally {
      wrapper.unmount()
      vi.restoreAllMocks()
      vi.unstubAllGlobals()
    }
  })
})

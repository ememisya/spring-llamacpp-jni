import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'
import { VNumberInput } from 'vuetify/components'
import EncoderLimitDialog from '@/components/chat/EncoderLimitDialog.vue'
import SpeechMemoryDialog from '@/components/chat/SpeechMemoryDialog.vue'

describe('EncoderLimitDialog', () => {
  it('offers to grow the context only when the model can fit the prompt', async () => {
    const encoderLimit = {
      model: 'Encoder',
      contextSize: 128,
      promptTokens: 300,
      modelContextSize: 256,
      saving: false,
    }
    const wrapper = mount(EncoderLimitDialog, {
      props: { encoderLimit },
      global: { stubs: { Teleport: true } },
    })
    try {
      const actions = () => wrapper.findAll('.v-card-actions button')
      expect(actions().map((button) => button.text())).toEqual([
        'Skip encoder request',
        'Truncate encoder input',
      ])
      await wrapper.setProps({
        encoderLimit: { ...encoderLimit, modelContextSize: 300 },
      })
      expect(actions()[2].text()).toBe('Grow context and retry')
      await actions()[2].trigger('click')
      expect(wrapper.emitted('choose')).toEqual([['grow']])
    } finally {
      wrapper.unmount()
    }
  })
})

describe('SpeechMemoryDialog', () => {
  it('only retries with a smaller positive number of contexts', async () => {
    const wrapper = mount(SpeechMemoryDialog, {
      props: { speechMemory: { model: 'Voice', contexts: 6, saving: false } },
      global: { stubs: { Teleport: true } },
    })
    try {
      const input = wrapper.getComponent(VNumberInput)
      const retry = wrapper.get('.v-card-actions button:last-child')
      for (const invalid of [null, 0, 2.5, 6]) {
        input.vm.$emit('update:modelValue', invalid)
        await nextTick()
        expect(retry.attributes('disabled')).toBeDefined()
      }
      input.vm.$emit('update:modelValue', 4)
      await nextTick()
      await retry.trigger('click')
      expect(wrapper.emitted('retry')).toEqual([[4]])
    } finally {
      wrapper.unmount()
    }
  })
})

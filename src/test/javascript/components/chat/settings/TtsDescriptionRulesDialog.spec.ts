import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { VTextarea } from 'vuetify/components'
import * as modelEntryApi from '@/api/model-entry'
import TtsDescriptionRulesDialog from '@/components/chat/settings/TtsDescriptionRulesDialog.vue'
import type { TtsDescriptionRuleSettings } from '@/model'

it('explains why a blank speech description blocks Done until corrected', async () => {
  const modelId = 42
  const saved: TtsDescriptionRuleSettings = {
    description: 'Speak gently.',
    emotions: [{ category: 'joy', operator: 'GT', threshold: 30, join: 'AND' }],
  }
  const description = 'Speak with enthusiasm.'
  const load = vi
    .spyOn(modelEntryApi, 'getTtsDescriptionRules')
    .mockResolvedValue({ rules: [saved] })
  const save = vi
    .spyOn(modelEntryApi, 'patchTtsDescriptionRules')
    .mockResolvedValue({ rules: [{ ...saved, description }] })
  const wrapper = mount(TtsDescriptionRulesDialog, {
    props: { modelId },
    global: { stubs: { Teleport: true } },
  })

  try {
    const button = (label: string) =>
      wrapper.findAll('button').find((item) => item.text() === label)!
    await button('Speech description rules').trigger('click')
    await flushPromises()

    const field = wrapper.getComponent(VTextarea)
    const textarea = field.get('textarea:not([readonly])')
    await textarea.setValue('   ')
    expect(field.get('.v-messages').text()).toBe(
      'Speech description cannot be blank.',
    )
    expect(button('Done').element.disabled).toBe(true)
    expect(save).not.toHaveBeenCalled()

    textarea.element.value = description
    await textarea.trigger('input')
    expect(save).not.toHaveBeenCalled()
    await textarea.trigger('change')
    await flushPromises()

    expect(save).toHaveBeenCalledExactlyOnceWith(modelId, [
      { op: 'test', path: '/rules', value: [saved] },
      { op: 'replace', path: '/rules/0/description', value: description },
    ])
    expect(field.find('.v-messages').exists()).toBe(false)
    expect(button('Done').element.disabled).toBe(false)
  } finally {
    wrapper.unmount()
    load.mockRestore()
    save.mockRestore()
  }
})

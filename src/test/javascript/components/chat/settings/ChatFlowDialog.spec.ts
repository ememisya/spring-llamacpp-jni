import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { VSelect, VTextField } from 'vuetify/components'
import ChatFlowDialog from '@/components/chat/settings/ChatFlowDialog.vue'
import ChatFlowRuleEditor from '@/components/chat/settings/ChatFlowRuleEditor.vue'
import { patchRuleFixture } from '../../../utils/rule-patch-fixture'
import * as chatFlowApi from '@/api/chat-flow'
import type { ModelEntry } from '@/domain'
import type { ChatFlowRuleSettings } from '@/model'

it('autosaves complete rule edits and order while keeping unfinished rules local', async () => {
  const models: ModelEntry[] = [
    {
      id: 1,
      label: 'First model',
      path: '/first.gguf',
      gpuLayers: 0,
      purpose: 'CHAT',
    },
    {
      id: 2,
      label: 'Second model',
      path: '/second.gguf',
      gpuLayers: 0,
      purpose: 'CHAT',
    },
  ]
  const saved: ChatFlowRuleSettings = {
    id: 8,
    previousModels: [],
    emotions: [{ category: 'joy', operator: 'LT', threshold: 14, join: 'AND' }],
    targetModelId: 1,
  }
  const removed: ChatFlowRuleSettings = { ...saved, id: 9, targetModelId: 2 }
  let current = [saved, removed]
  const get = vi
    .spyOn(chatFlowApi, 'getChatFlow')
    .mockImplementation(async () => ({ rules: current }))
  const save = vi
    .spyOn(chatFlowApi, 'patchChatFlow')
    .mockImplementation(async (operations) => {
      current = patchRuleFixture(current, JSON.stringify(operations)).map(
        (rule) => (rule.id === undefined ? { ...rule, id: 10 } : rule),
      )
      return { rules: current }
    })
  const wrapper = mount(ChatFlowDialog, {
    props: { models },
    global: { stubs: { Teleport: true } },
  })

  try {
    const button = (label: string) =>
      wrapper.findAll('button').find((item) => item.text() === label)!
    await button('Chat Flow').trigger('click')
    await flushPromises()
    const editors = () => wrapper.findAllComponents(ChatFlowRuleEditor)
    await editors()[1].get('button[aria-label="Remove rule"]').trigger('click')
    await flushPromises()
    expect(save).toHaveBeenCalledWith([
      { op: 'test', path: '/rules', value: [saved, removed] },
      { op: 'remove', path: '/rules/1' },
    ])
    const threshold = editors()[0].get('input[type="number"]')
    threshold.element.value = '15'
    await threshold.trigger('input')
    expect(save).toHaveBeenCalledTimes(1)
    await threshold.trigger('change')
    await flushPromises()
    await button('Add rule').trigger('click')
    expect(button('Done').attributes('disabled')).toBeDefined()
    expect(save).toHaveBeenCalledTimes(2)

    const newRule = editors()[1]
    const select = (label: string) =>
      newRule
        .findAllComponents(VSelect)
        .find((field) => field.props('label') === label)!
    const previous = select('If previous model was')
    const emotion = select('Emotion')
    const target = select('Then switch model to')
    const score = newRule
      .findAllComponents(VTextField)
      .find((field) => field.props('label') === 'Score')!
    expect(emotion.get('.v-messages').text()).toBe('Select an emotion.')
    expect(target.get('.v-messages').text()).toBe('Select a destination model.')
    expect(score.get('.v-messages').text()).toBe('Enter a score.')

    expect(previous.props('multiple')).toBe(true)
    await previous.vm.$emit('update:modelValue', [1, 2])
    await emotion.vm.$emit('update:modelValue', 'anger')
    await select('Compare').vm.$emit('update:modelValue', 'GTE')
    await target.vm.$emit('update:modelValue', 2)
    await score.get('input').setValue('101')
    expect(score.get('.v-messages').text()).toBe('Enter a score from 0 to 100.')
    expect(button('Done').element.disabled).toBe(true)
    expect(save).toHaveBeenCalledTimes(2)

    await score.get('input').setValue('30')
    await flushPromises()
    expect(emotion.find('.v-messages').exists()).toBe(false)
    expect(target.find('.v-messages').exists()).toBe(false)
    expect(score.find('.v-messages').exists()).toBe(false)
    expect(button('Done').element.disabled).toBe(false)
    expect(save).toHaveBeenCalledTimes(3)
    await newRule.get('button[aria-label="Move rule up"]').trigger('click')
    await flushPromises()
    expect(save).toHaveBeenCalledTimes(4)
    await button('Done').trigger('click')

    expect(current).toEqual([
      {
        id: 10,
        previousModels: [1, 2],
        emotions: [
          { category: 'anger', operator: 'GTE', threshold: 30, join: 'AND' },
        ],
        targetModelId: 2,
      },
      {
        id: 8,
        previousModels: [],
        emotions: [
          { category: 'joy', operator: 'LT', threshold: 15, join: 'AND' },
        ],
        targetModelId: 1,
      },
    ])
  } finally {
    wrapper.unmount()
    get.mockRestore()
    save.mockRestore()
  }
})

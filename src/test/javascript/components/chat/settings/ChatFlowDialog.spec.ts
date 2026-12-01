import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { VSelect } from 'vuetify/components'
import ChatFlowDialog from '@/components/chat/settings/ChatFlowDialog.vue'
import ChatFlowRuleEditor from '@/components/chat/settings/ChatFlowRuleEditor.vue'
import * as chatFlowApi from '@/api/chat-flow'
import type { ChatFlowRule, ModelEntry } from '@/types'

it('edits and reorders the rules before saving the full list', async () => {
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
  const saved: ChatFlowRule = {
    id: 8,
    previousModels: [],
    emotions: [{ category: 'joy', operator: 'LT', threshold: 14, join: 'AND' }],
    targetModelId: 1,
  }
  const removed: ChatFlowRule = { ...saved, id: 9, targetModelId: 2 }
  const get = vi
    .spyOn(chatFlowApi, 'getChatFlow')
    .mockResolvedValue([saved, removed])
  const save = vi.spyOn(chatFlowApi, 'putChatFlow').mockResolvedValue([])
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
    await editors()[0].get('input[type="number"]').setValue('15')
    await button('Add rule').trigger('click')
    expect(button('Save rules').attributes('disabled')).toBeDefined()

    const newRule = editors()[1]
    const select = (label: string) =>
      newRule
        .findAllComponents(VSelect)
        .find((field) => field.props('label') === label)!
    const previous = select('If previous model was')
    expect(previous.props('multiple')).toBe(true)
    await previous.vm.$emit('update:modelValue', [1, 2])
    await select('Emotion').vm.$emit('update:modelValue', 'anger')
    await select('Compare').vm.$emit('update:modelValue', 'GTE')
    await newRule.get('input[type="number"]').setValue('30')
    await select('Then switch model to').vm.$emit('update:modelValue', 2)
    await newRule.get('button[aria-label="Move rule up"]').trigger('click')
    await button('Save rules').trigger('click')
    await flushPromises()

    expect(save).toHaveBeenCalledWith([
      {
        id: null,
        previousModels: [
          { modelId: 1, join: 'OR' },
          { modelId: 2, join: 'OR' },
        ],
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

import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { expect, it } from 'vitest'
import ManageSummariesDialog from '@/components/chat/settings/ManageSummariesDialog.vue'
import { useChatStore } from '@/store/chatStore'
import { useModelCatalogStore } from '@/store/modelCatalogStore'

it('creates, updates, and deletes a summary while keeping the original message', async () => {
  const pinia = createPinia()
  const chat = useChatStore(pinia)
  chat.addMessage({ id: 1, role: 'user', content: 'Original message' })
  const wrapper = mount(ManageSummariesDialog, {
    props: { modelValue: false, disabled: false },
    global: { plugins: [pinia], stubs: { Teleport: true } },
  })
  try {
    const button = (text: string) =>
      wrapper.findAll('button').find((item) => item.text() === text)!
    await wrapper.setProps({ modelValue: true })
    await button('New summary').trigger('click')
    await wrapper.get('textarea').setValue('Draft summary')
    await button('Create summary').trigger('click')
    expect(chat.summaries).toEqual([
      { id: expect.any(String), content: 'Draft summary', messageIds: [] },
    ])
    const entry = chat.summaries[0]!
    chat.setMessageSummary(chat.messages[0]!, entry.id)
    await wrapper.get('textarea').setValue('Edited summary')
    expect(chat.summaries[0]).toMatchObject({
      content: 'Edited summary',
      messageIds: [1],
    })
    await button('Delete summary').trigger('click')
    expect(chat.summaries).toEqual([])
    expect(chat.messages).toEqual([
      { id: 1, role: 'user', content: 'Original message' },
    ])
  } finally {
    wrapper.unmount()
  }
})

it('offers the configured model for drafts but keeps missing historical models read-only', async () => {
  const pinia = createPinia()
  const catalog = useModelCatalogStore(pinia)
  catalog.models = [
    {
      id: 4,
      label: 'Current',
      path: 'model.gguf',
      purpose: 'SUMMARY',
      gpuLayers: 0,
    },
  ]
  catalog.summaryModelId = 4
  const chat = useChatStore(pinia)
  chat.restoreTranscript(
    [{ id: 11, role: 'user', content: 'Question' }],
    [
      {
        content: 'Old answer',
        messageIndexes: [0],
        details: {
          modelId: 3,
          model: 'Previous',
          batchPercent: 25,
          contextPercent: 26,
        },
      },
    ],
  )
  const wrapper = mount(ManageSummariesDialog, {
    props: { modelValue: false, disabled: false },
    global: { plugins: [pinia], stubs: { Teleport: true } },
  })
  try {
    await wrapper.setProps({ modelValue: true })
    const button = (label: string) =>
      wrapper.findAll('button').find((item) => item.text() === label)!
    expect(wrapper.text()).toContain('Previous')
    expect(button('Parameters').element.disabled).toBe(true)
    await button('New summary').trigger('click')
    expect(wrapper.text()).toContain('Current')
    await button('Parameters').trigger('click')
    expect(wrapper.emitted('parameters')).toEqual([[4]])
  } finally {
    wrapper.unmount()
  }
})

it('lists every summary in the restored chat and edits or deletes the selected entry', async () => {
  const pinia = createPinia()
  const chat = useChatStore(pinia)
  chat.restoreTranscript(
    [
      { id: 11, role: 'user', content: 'First message' },
      { id: 12, role: 'assistant', content: 'Second message' },
    ],
    [
      { content: 'Earlier merged summary', messageIndexes: [] },
      { content: 'Another summary', messageIndexes: [0] },
      { content: 'Latest summary', messageIndexes: [1] },
    ],
  )
  const wrapper = mount(ManageSummariesDialog, {
    props: { modelValue: false, disabled: false },
    global: { plugins: [pinia], stubs: { Teleport: true } },
  })
  try {
    await wrapper.setProps({ modelValue: true })
    const list = wrapper.get('[aria-label="Summaries"]')
    const entries = list.findAll('button')
    expect(entries).toHaveLength(3)
    expect(entries[0].text()).toContain('Earlier merged summary')
    expect(entries[1].text()).toContain('Another summary')
    expect(entries[2].text()).toContain('Latest summary')
    expect(entries[2].attributes('aria-pressed')).toBe('true')

    await entries[0].trigger('click')
    expect(wrapper.get('textarea').element.value).toBe('Earlier merged summary')
    await wrapper.get('textarea').setValue('Updated earlier summary')
    expect(chat.summaries[0]?.content).toBe('Updated earlier summary')

    await entries[1].trigger('click')
    const remove = wrapper
      .findAll('button')
      .find((item) => item.text() === 'Delete summary')!
    await remove.trigger('click')
    expect(list.findAll('button')).toHaveLength(2)
    expect(chat.summaries.map(({ content }) => content)).toEqual([
      'Updated earlier summary',
      'Latest summary',
    ])
    expect(chat.messages.map(({ id }) => id)).toEqual([11, 12])
  } finally {
    wrapper.unmount()
  }
})

import { flushPromises, mount } from '@vue/test-utils'
import type { Window } from 'happy-dom'
import { nextTick } from 'vue'
import { afterEach, describe, it, expect, vi } from 'vitest'
import ChatStateSelect from '@/components/chat/ChatStateSelect.vue'
import * as api from '@/api/chat-state'
import type { ChatStateIdentifier } from '@/model'

const saved = {
  id: 42,
  name: 'Zen',
  timestamp: '2026-12-04T12:00:00',
  modelCount: 5,
  chatModelLabel: 'Writer',
  speechModelLabel: 'Voice',
}
const earlier = {
  ...saved,
  id: 7,
  name: 'Alpha',
  timestamp: '2024-01-02T23:45:06.123456',
}

async function openPicker(
  states: ChatStateIdentifier[] = [{ ...saved }, { ...earlier }],
) {
  vi.spyOn(api, 'getChatStateIdentifiers').mockResolvedValue(states)
  const wrapper = mount(ChatStateSelect, {
    global: {
      stubs: {
        Teleport: true,
        VCalendar: {
          inheritAttrs: false,
          props: ['events'],
          template: '<slot name="event" :event="events[0]" />',
        },
      },
    },
  })
  await flushPromises()
  return wrapper
}

afterEach(() => vi.restoreAllMocks())

describe('ChatStateSelect.vue', () => {
  it('shows saves across years and filters by name and inclusive dates in the sortable list', async () => {
    const wrapper = await openPicker()
    try {
      expect(api.getChatStateIdentifiers).toHaveBeenCalledWith()
      expect(wrapper.get('strong').text()).toBe('Zen')
      await wrapper.findAll('[role=tab]')[1].trigger('click')
      expect(wrapper.text()).toContain('From date')
      expect(wrapper.text()).toContain('To date')
      expect(wrapper.text()).toContain('Registered Models')
      expect(wrapper.text()).not.toContain('Chat model')
      expect(wrapper.text()).not.toContain('Text-to-Speech')
      expect(wrapper.get('thead').text()).toContain('Actions')
      expect(
        wrapper.findAll('tbody button.state-details').map((b) => b.text()),
      ).toEqual(['Details', 'Details'])
      expect(wrapper.find('tbody [aria-label="Load State"]').exists()).toBe(
        false,
      )
      expect(wrapper.find('tbody [aria-label="Delete State"]').exists()).toBe(
        false,
      )
      const names = () =>
        wrapper
          .findAll('tbody button.state-name')
          .map((button) => button.text())
      expect(names()).toEqual(['Zen', 'Alpha'])
      await wrapper.findAll('thead th')[0].trigger('click')
      expect(names()).toEqual(['Alpha', 'Zen'])
      await wrapper.findAll('thead th')[0].trigger('click')
      expect(names()).toEqual(['Zen', 'Alpha'])
      await wrapper.findAll('thead th')[1].trigger('click')
      expect(names()).toEqual(['Alpha', 'Zen'])
      await wrapper.get('input[type="text"]').setValue('ALP')
      expect(names()).toEqual(['Alpha'])
      const [start, end] = wrapper.findAll('input[type="date"]')
      await start.setValue('2025-01-01')
      expect(wrapper.text()).toContain('No saved states match')
      await start.setValue('2024-01-02')
      await end.setValue('2024-01-02')
      expect(names()).toEqual(['Alpha'])
      await wrapper.get('button[aria-label="Clear filters"]').trigger('click')
      expect(names()).toEqual(['Alpha', 'Zen'])
      await wrapper.findAll('[role=tab]')[0].trigger('click')
      expect(wrapper.get('strong').text()).toBe('Zen')
    } finally {
      wrapper.unmount()
    }
  })

  it('edits names with Enter, Escape or blur without opening details', async () => {
    const rename = vi.spyOn(api, 'putStateName').mockResolvedValue()
    const wrapper = await openPicker()
    try {
      await wrapper.findAll('[role=tab]')[1].trigger('click')
      await wrapper.get('tbody button.state-name').trigger('click')
      expect(wrapper.find('.v-dialog').exists()).toBe(false)
      const field = wrapper.get<HTMLInputElement>('tbody input')
      await field.trigger('click')
      expect(wrapper.find('.v-dialog').exists()).toBe(false)
      expect(field.element.value).toBe('Zen')
      await field.setValue('  Another name ')
      await field.trigger('keydown.enter')
      await flushPromises()
      expect(rename).toHaveBeenCalledWith(42, { name: 'Another name' })
      expect(wrapper.get('tbody button.state-name').text()).toBe('Another name')
      await wrapper.get('tbody button.state-name').trigger('click')
      await wrapper.get('tbody input').setValue('Discard me')
      await wrapper.get('tbody input').trigger('keydown.esc')
      expect(rename).toHaveBeenCalledTimes(1)
      expect(wrapper.get('tbody button.state-name').text()).toBe('Another name')
      await wrapper.get('tbody button.state-name').trigger('click')
      await wrapper.get('tbody input').setValue(' ')
      await wrapper.get('tbody input').trigger('blur')
      await flushPromises()
      expect(rename).toHaveBeenLastCalledWith(42, { name: null })
      expect(wrapper.get('tbody button.state-name').text()).toBe(
        'Saved State #42',
      )
      expect(wrapper.find('.v-dialog').exists()).toBe(false)
      expect(wrapper.emitted('load-state')).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('distinguishes unnamed saves on the same date by ID in both views', async () => {
    const wrapper = await openPicker([
      { ...saved, name: null },
      { ...saved, id: 41, name: null, timestamp: '2026-12-04T11:00:00' },
    ])
    try {
      expect(wrapper.get('strong').text()).toBe('Saved State #42')
      await wrapper.findAll('[role=tab]')[1].trigger('click')
      expect(wrapper.findAll('tbody .state-name').map((b) => b.text())).toEqual(
        ['Saved State #42', 'Saved State #41'],
      )
      await wrapper.get('input[type="text"]').setValue('#41')
      expect(wrapper.findAll('tbody tr')).toHaveLength(1)
      await wrapper.get('tbody button.state-details').trigger('click')
      expect(wrapper.get('.v-card-title button.state-name').text()).toBe(
        'Saved State #41',
      )
    } finally {
      wrapper.unmount()
    }
  })

  it('opens the calendar details dialog only from the Details button', async () => {
    const wrapper = await openPicker()
    try {
      await wrapper.findAll('[role=tab]')[1].trigger('click')
      const row = wrapper.findAll('tbody tr')[1]
      expect(row.get('time').text()).toBe('2024-01-02 23:45:06')
      expect(row.get('time').attributes('datetime')).toBe(earlier.timestamp)
      await row.get('time').trigger('click')
      expect(wrapper.find('.v-dialog').exists()).toBe(false)
      await row.get('button.state-details').trigger('click')
      expect(wrapper.emitted('load-state')).toBeUndefined()
      expect(wrapper.get('.v-card-title button.state-name').text()).toBe(
        'Alpha',
      )
      expect(wrapper.get('.v-card-text').text()).toContain(
        '2024-01-02 23:45:06',
      )
      expect(wrapper.get('.v-card-actions').text()).toContain('Delete')
      await wrapper.get('button[aria-label="Load State"]').trigger('click')
      expect(wrapper.emitted('load-state')).toEqual([[7]])
    } finally {
      wrapper.unmount()
    }
  })

  it('returns to the same details dialog after canceling deletion', async () => {
    const wrapper = await openPicker()
    try {
      await wrapper.findAll('[role=tab]')[1].trigger('click')
      await wrapper.get('tbody button.state-details').trigger('click')
      const action = (label: string) =>
        wrapper
          .findAll('.v-card-actions button')
          .find((b) => b.text() === label)!
      await action('Delete').trigger('click')
      await action('Cancel').trigger('click')
      expect(wrapper.get('.v-card-title button.state-name').text()).toBe('Zen')
      expect(wrapper.find('button[aria-label="Load State"]').exists()).toBe(
        true,
      )
      expect(wrapper.emitted('load-state')).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('edits the calendar title in place and confirms deletion from row details', async () => {
    const rename = vi.spyOn(api, 'putStateName').mockResolvedValue()
    const remove = vi.spyOn(api, 'deleteChatState').mockResolvedValue()
    const wrapper = await openPicker()
    try {
      await wrapper.get('strong').trigger('click')
      await wrapper.get('.v-card-title button.state-name').trigger('click')
      await wrapper.get('.v-card-title input').setValue('Updated')
      await wrapper.get('.v-card-title input').trigger('keydown.enter')
      await flushPromises()
      expect(rename).toHaveBeenCalledWith(42, { name: 'Updated' })
      expect(wrapper.get('strong').text()).toBe('Updated')
      await wrapper
        .findAll('button')
        .find((b) => b.text() === 'Close')!
        .trigger('click')
      await wrapper.findAll('[role=tab]')[1].trigger('click')
      await wrapper.get('tbody button.state-details').trigger('click')
      expect(wrapper.get('.v-card-title button.state-name').text()).toBe(
        'Updated',
      )
      await wrapper
        .findAll('.v-card-actions button')
        .find((b) => b.text() === 'Delete')!
        .trigger('click')
      expect(remove).not.toHaveBeenCalled()
      await wrapper
        .findAll('button')
        .find((b) => b.text() === 'Delete State')!
        .trigger('click')
      await flushPromises()
      expect(remove).toHaveBeenCalledWith(42)
      expect(wrapper.get('tbody button.state-name').text()).toBe('Alpha')
    } finally {
      wrapper.unmount()
    }
  })

  it('shortens the load label on small screens and still loads the selected state', async () => {
    const { happyDOM, innerWidth } = window as unknown as Window
    happyDOM.setViewport({ width: 960 })
    const wrapper = await openPicker()
    try {
      await wrapper.get('strong').trigger('click')
      const load = wrapper.get('button[aria-label="Load State"]')
      expect(load.text()).toBe('Load State')
      happyDOM.setViewport({ width: 390 })
      await nextTick()
      expect(load.text()).toBe('Load')
      await load.trigger('click')
      expect(wrapper.emitted('load-state')).toEqual([[42]])
    } finally {
      wrapper.unmount()
      happyDOM.setViewport({ width: innerWidth })
    }
  })
})

import { mount } from '@vue/test-utils'
import type { Window } from 'happy-dom'
import { nextTick } from 'vue'
import { describe, it, expect } from 'vitest'
import ChatStateSelect from '@/components/chat/ChatStateSelect.vue'

describe('ChatStateSelect.vue', () => {
  it('selects the current year on mount', () => {
    const wrapper = mount(ChatStateSelect, {
      props: {
        chatStateIdentifierMap: new Map(),
      },
      global: {
        stubs: {
          VCalendar: true,
        },
      },
    })

    const currentYear = new Date().getFullYear()
    expect(wrapper.emitted('select-year')).toEqual([[currentYear]])
  })

  it('shortens the load label on small screens and still loads the selected state', async () => {
    const { happyDOM, innerWidth } = window as unknown as Window
    happyDOM.setViewport({ width: 960 })
    const wrapper = mount(ChatStateSelect, {
      props: {
        chatStateIdentifierMap: new Map([
          [2026, [{ id: 42, timestamp: '2026-12-04T12:00:00' }]],
        ]),
      },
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

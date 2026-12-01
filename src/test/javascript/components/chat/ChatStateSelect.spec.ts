import { mount } from '@vue/test-utils'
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
})

import { mount } from '@vue/test-utils'
import { describe, it, expect } from 'vitest'
import { VTooltip } from 'vuetify/components'
import ChatBottom from '@/components/chat/ChatBottom.vue'

describe('ChatBottom.vue', () => {
  it('shows context usage and keeps the message count in its tooltip', async () => {
    const wrapper = mount(ChatBottom, {
      props: {
        currentTokens: 5,
        maxTokens: 10,
        messagesLength: 3,
      },
    })

    expect(wrapper.text()).toContain('50%')
    const progress = wrapper.get('[role="progressbar"][aria-hidden="false"]')
    expect(progress.attributes('aria-valuenow')).toBe('5')
    const tooltip = wrapper.getComponent(VTooltip)
    expect(tooltip.props('text')).toBe('3 message(s)')
    expect(wrapper.text()).not.toContain('3 message(s)')
    await wrapper.setProps({ messagesLength: 1 })
    expect(tooltip.props('text')).toBe('1 message(s)')
    await wrapper.setProps({ messagesLength: 0 })
    expect(tooltip.props('text')).toBe('0 message(s)')
    await wrapper.setProps({ currentTokens: 0 })
    expect(wrapper.text()).toMatch(/Context\s+0%/)
    expect(progress.attributes('aria-valuenow')).toBeUndefined()
    await wrapper.setProps({ currentTokens: 15 })
    expect(wrapper.text()).toMatch(/Context\s+100%/)
    expect(progress.attributes('aria-valuenow')).toBe('10')
  })

  it('opens and closes usage with the toggle or a horizontal swipe', async () => {
    const wrapper = mount(ChatBottom, {
      attachTo: document.body,
      props: { currentTokens: 50, maxTokens: 80, messagesLength: 2 },
    })
    const button = wrapper.get('button[aria-expanded]')
    const stats = wrapper.get('.chat-stats')
    expect(button.attributes('aria-expanded')).toBe('false')
    expect(stats.isVisible()).toBe(false)
    await button.trigger('click')
    expect(button.attributes('aria-expanded')).toBe('true')
    expect(stats.isVisible()).toBe(true)
    async function swipe(x: number, y: number) {
      const bar = wrapper.get('.chat-bottom')
      await bar.trigger('touchstart', {
        touches: [{ identifier: 1, clientX: 100, clientY: 100 }],
      })
      await bar.trigger('touchend', {
        changedTouches: [{ identifier: 1, clientX: x, clientY: y }],
      })
    }
    await swipe(154, 220)
    expect(stats.isVisible()).toBe(true)
    await swipe(192, 102)
    expect(stats.isVisible()).toBe(false)
    await swipe(12, 95)
    expect(stats.isVisible()).toBe(true)
    wrapper.unmount()
  })

  it('renders custom prepend slot content', () => {
    const wrapper = mount(ChatBottom, {
      props: { currentTokens: 0, maxTokens: 10, messagesLength: 0 },
      slots: {
        prepend: 'Custom Content',
      },
    })

    expect(wrapper.text()).toContain('Custom Content')
  })
})

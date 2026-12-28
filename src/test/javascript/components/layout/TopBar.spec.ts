import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import { h } from 'vue'
import { VAppBarNavIcon, VLayout } from 'vuetify/components'
import { identity } from '@/utils/workspace'
import TopBar from '@/components/layout/TopBar.vue'

it('renders the supplied actions and emits toggle-drawer from the navigation icon', async () => {
  identity.value = { id: 'id', username: 'Login only' }
  const wrapper = mount(VLayout, {
    slots: {
      default: () => h(TopBar, null, { actions: () => 'Toolbar actions' }),
    },
  })
  try {
    const toolbar = wrapper.getComponent(TopBar)
    expect(toolbar.text()).not.toContain('Login only')
    expect(toolbar.text()).toContain('Toolbar actions')
    await toolbar.getComponent(VAppBarNavIcon).trigger('click')
    expect(toolbar.emitted('toggle-drawer')).toEqual([[]])
  } finally {
    wrapper.unmount()
    identity.value = undefined
  }
})

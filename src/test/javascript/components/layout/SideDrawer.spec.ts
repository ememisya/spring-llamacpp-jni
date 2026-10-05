import { mount } from '@vue/test-utils'
import { describe, it, expect } from 'vitest'
import { VLayout } from 'vuetify/components' // Import VBtn for querying
import { h } from 'vue'
import SideDrawer from '@/components/layout/SideDrawer.vue'

describe('SideDrawer.vue', () => {
  it('renders provided slot content', () => {
    const wrapper = mount(VLayout, {
      slots: {
        default: () =>
          h(
            SideDrawer,
            { drawer: true },
            {
              content: () => 'Menu Items', // 3rd Arg: Slots Object
            },
          ),
      },
    })

    expect(wrapper.text()).toContain('Menu Items')
  })
})

import { mount } from '@vue/test-utils'
import { afterEach, describe, it, expect } from 'vitest'
import { VLayout, VBtn, VCheckbox } from 'vuetify/components'
import TopBar from '@/components/layout/TopBar.vue'
import { nextTick } from 'vue'
import { h } from 'vue'
import i18n from '@/plugins/i18n'

const initialLocale = i18n.global.locale.value

async function openToolbarActions(topBar: ReturnType<typeof mount>) {
  const activator = topBar
    .findAllComponents(VBtn)
    .find(
      (button) =>
        button.attributes('aria-label') ===
        i18n.global.t('toolbarActionsTitle'),
    )
  if (!activator) throw new Error('Could not find Toolbar actions button')
  await activator.trigger('click')
  await nextTick()
}

afterEach(() => {
  i18n.global.locale.value = initialLocale
})

describe('TopBar.vue', () => {
  it('emits clear-chat when delete button is clicked', async () => {
    const wrapper = mount(VLayout, {
      slots: {
        default: () =>
          h(TopBar, {
            chatParamsLogIdentifierMap: new Map(), // Props go directly inside h() for a slot
          }),
      },
    })

    // Find the TopBar component instance first
    const topBar = wrapper.findComponent(TopBar)
    await openToolbarActions(topBar)
    const buttons = topBar.findAllComponents(VBtn)

    const clearBtn = buttons.find((btn) => btn.props('icon') === 'mdi-delete')

    if (!clearBtn) throw new Error('Could not find Clear button')
    // Trigger the click event
    await clearBtn.trigger('click')
    // Wait for Vue and Vuetify to settle their internal event pipelines
    await nextTick()

    expect(topBar.emitted('clear-chat')).toBeTruthy()
  })

  it('emits save-chat when save button is clicked', async () => {
    const wrapper = mount(VLayout, {
      slots: {
        default: () =>
          h(TopBar, {
            chatParamsLogIdentifierMap: new Map(), // Props go directly inside h() for a slot
          }),
      },
    })

    // Find the TopBar component instance first
    const topBar = wrapper.findComponent(TopBar)
    await openToolbarActions(topBar)
    const buttons = topBar.findAllComponents(VBtn)

    const saveBtn = buttons.find(
      (btn) => btn.props('icon') === 'mdi-content-save',
    )

    if (!saveBtn) throw new Error('Could not find Clear button')
    // Trigger the click event
    await saveBtn.trigger('click')
    // Wait for Vue and Vuetify to settle their internal event pipelines
    await nextTick()

    expect(topBar.emitted('post-chat-params-log')).toBeTruthy()
  })

  it('localizes the ignore-top-emotion checkbox', async () => {
    i18n.global.locale.value = 'tr'
    const warnings: string[] = []
    const wrapper = mount(VLayout, {
      global: {
        config: { warnHandler: (message) => warnings.push(message) },
        stubs: { Transition: false, TransitionGroup: false },
      },
      slots: {
        default: () =>
          h(TopBar, {
            chatParamsLogIdentifierMap: new Map(),
            t5Configured: true,
          }),
      },
    })
    const topBar = wrapper.findComponent(TopBar)
    await openToolbarActions(topBar)
    const settingsButton = topBar
      .findAllComponents(VBtn)
      .find((button) => button.props('icon') === 'mdi-cog')
    if (!settingsButton) throw new Error('Could not find Settings button')
    await settingsButton.trigger('click')
    await nextTick()

    const checkbox = wrapper.findComponent(VCheckbox)
    expect(checkbox.exists()).toBe(true)
    expect(checkbox.props('label')).toBe('En yüksek duyguyu yoksay')
    expect(warnings).toEqual([])
  })
})

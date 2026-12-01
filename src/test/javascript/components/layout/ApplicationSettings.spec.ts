import { mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, describe, it, expect } from 'vitest'
import { VBtn, VCheckbox, VSpeedDial, VSwitch } from 'vuetify/components'
import ApplicationSettings from '@/components/layout/ApplicationSettings.vue'
import i18n from '@/plugins/i18n'

const initialLocale = i18n.global.locale.value
const initialTitle = document.title

function toolbarButton(wrapper: VueWrapper, icon: string) {
  const button = wrapper
    .findAllComponents(VBtn)
    .find((candidate) => candidate.props('icon') === icon)
  if (!button) throw new Error(`Missing toolbar button ${icon}`)
  return button
}

afterEach(() => {
  i18n.global.locale.value = initialLocale
  document.title = initialTitle
  localStorage.removeItem('user-theme')
  localStorage.removeItem('user-locale')
})

describe('ApplicationSettings.vue', () => {
  it.each([
    ['mdi-delete', 'clear-chat'],
    ['mdi-content-save', 'save-state'],
  ])('emits %s action and closes the speed dial', async (icon, event) => {
    const wrapper = mount(ApplicationSettings)
    try {
      await toolbarButton(wrapper, 'mdi-menu-open').trigger('click')
      await toolbarButton(wrapper, icon).trigger('click')

      expect(wrapper.emitted(event)).toEqual([[]])
      expect(wrapper.getComponent(VSpeedDial).props('modelValue')).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('localizes the T5 preference and emits its new value', async () => {
    i18n.global.locale.value = 'tr'
    const warnings: string[] = []
    const wrapper = mount(ApplicationSettings, {
      props: { t5Configured: true },
      global: {
        config: { warnHandler: (message) => warnings.push(message) },
        stubs: { Transition: false, TransitionGroup: false },
      },
    })
    try {
      await toolbarButton(wrapper, 'mdi-menu-open').trigger('click')
      await toolbarButton(wrapper, 'mdi-cog').trigger('click')

      const checkbox = wrapper.getComponent(VCheckbox)
      expect(checkbox.props('label')).toBe('En yüksek duyguyu yoksay')
      await checkbox.get('input').setValue(true)
      expect(wrapper.emitted('update-ignore-top-emotion')).toEqual([[true]])
      expect(warnings).toEqual([])
    } finally {
      wrapper.unmount()
    }
  })

  it('persists theme and language changes', async () => {
    const wrapper = mount(ApplicationSettings)
    try {
      await toolbarButton(wrapper, 'mdi-menu-open').trigger('click')
      await toolbarButton(wrapper, 'mdi-cog').trigger('click')

      const [theme, language] = wrapper.findAllComponents(VSwitch)
      const currentTheme = theme.props('modelValue')
      await theme.get('input').setValue(!currentTheme)
      expect(localStorage.getItem('user-theme')).toBe(
        currentTheme ? 'light' : 'dark',
      )
      await theme.get('input').setValue(Boolean(currentTheme))

      await language.get('input').setValue(true)
      expect(i18n.global.locale.value).toBe('tr')
      expect(localStorage.getItem('user-locale')).toBe('tr')
      expect(document.title).toBe(i18n.global.t('appTitle'))
    } finally {
      wrapper.unmount()
    }
  })
})

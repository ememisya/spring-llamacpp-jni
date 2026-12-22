import { mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, describe, it, expect, vi } from 'vitest'
import { VBtn, VSpeedDial, VSwitch } from 'vuetify/components'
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

  it.each([
    ['Manage summaries', 'manage-summaries'],
    ['Export Chat', 'export-chat'],
  ])('opens %s from the settings menu', async (label, event) => {
    const wrapper = mount(ApplicationSettings, {
      global: { stubs: { Teleport: true } },
    })
    try {
      await toolbarButton(wrapper, 'mdi-menu-open').trigger('click')
      await toolbarButton(wrapper, 'mdi-cog').trigger('click')
      const button = wrapper
        .findAll('button')
        .find((item) => item.text() === label)!
      await button.trigger('click')
      if (event === 'export-chat') {
        const format = wrapper
          .findAll('.v-list-item')
          .find((item) => item.text() === 'Plain text (.txt)')!
        await format.trigger('click')
      }
      expect(wrapper.emitted(event)).toEqual(
        event === 'export-chat' ? [['txt']] : [[]],
      )
    } finally {
      wrapper.unmount()
    }
  })

  it('lets an empty chat import a JSON file and ignores cancellation', async () => {
    const wrapper = mount(ApplicationSettings, {
      props: { exportDisabled: true },
      global: { stubs: { Teleport: true } },
    })
    try {
      await toolbarButton(wrapper, 'mdi-menu-open').trigger('click')
      await toolbarButton(wrapper, 'mdi-cog').trigger('click')
      const buttons = wrapper.findAll('button')
      expect(
        buttons.find((item) => item.text() === 'Export Chat')!.element.disabled,
      ).toBe(true)
      const picker = wrapper.get('input[type="file"]')
      expect(picker.attributes('accept')).toContain('.json')
      const click = vi.spyOn(picker.element, 'click')
      await buttons
        .find((item) => item.text() === 'Import Chat')!
        .trigger('click')
      expect(click).toHaveBeenCalledOnce()
      await picker.trigger('change')
      expect(wrapper.emitted('import-chat')).toBeUndefined()

      const file = new File(['[]'], 'chat.json')
      Object.defineProperty(picker.element, 'files', { value: [file] })
      await picker.trigger('change')
      expect(wrapper.emitted('import-chat')).toEqual([[file]])
      expect(wrapper.getComponent(VSpeedDial).props('modelValue')).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })
})

import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useTheme } from 'vuetify'

export function useAppearance() {
  const { locale, t } = useI18n()
  const theme = useTheme()
  const isDarkTheme = computed({
    get: () => theme.global.current.value.dark,
    set: (dark) => {
      theme.change(dark ? 'dark' : 'light')
      localStorage.setItem('user-theme', theme.global.name.value)
    },
  })

  const isPrimaryLocale = computed({
    get: () => locale.value === 'tr',
    set: (primary) => {
      locale.value = primary ? 'tr' : 'en'
      document.title = t('appTitle')
      localStorage.setItem('user-locale', locale.value)
    },
  })

  return { isDarkTheme, isPrimaryLocale }
}

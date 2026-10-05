import '@mdi/font/css/materialdesignicons.css'
import 'vuetify/styles'
import { createVuetify } from 'vuetify'
import { aliases, mdi } from 'vuetify/iconsets/mdi'
import { VAlert } from 'vuetify/components/VAlert'
import {
  VAppBar,
  VAppBarNavIcon,
  VAppBarTitle,
} from 'vuetify/components/VAppBar'
import { VAutocomplete } from 'vuetify/components/VAutocomplete'
import { VAvatar } from 'vuetify/components/VAvatar'
import { VBottomNavigation } from 'vuetify/components/VBottomNavigation'
import { VBtn } from 'vuetify/components/VBtn'
import { VBtnToggle } from 'vuetify/components/VBtnToggle'
import { VCalendar } from 'vuetify/components/VCalendar'
import {
  VCard,
  VCardActions,
  VCardText,
  VCardTitle,
} from 'vuetify/components/VCard'
import { VCheckbox } from 'vuetify/components/VCheckbox'
import { VDialog } from 'vuetify/components/VDialog'
import { VDivider } from 'vuetify/components/VDivider'
import { VForm } from 'vuetify/components/VForm'
import { VCol, VContainer, VRow, VSpacer } from 'vuetify/components/VGrid'
import { VIcon } from 'vuetify/components/VIcon'
import { VImg } from 'vuetify/components/VImg'
import { VLayout } from 'vuetify/components/VLayout'
import { VList, VListItem } from 'vuetify/components/VList'
import { VMain } from 'vuetify/components/VMain'
import { VMenu } from 'vuetify/components/VMenu'
import { VNavigationDrawer } from 'vuetify/components/VNavigationDrawer'
import { VNumberInput } from 'vuetify/components/VNumberInput'
import { VProgressCircular } from 'vuetify/components/VProgressCircular'
import { VProgressLinear } from 'vuetify/components/VProgressLinear'
import { VRadio } from 'vuetify/components/VRadio'
import { VRadioGroup } from 'vuetify/components/VRadioGroup'
import { VSelect } from 'vuetify/components/VSelect'
import { VSheet } from 'vuetify/components/VSheet'
import { VSlider } from 'vuetify/components/VSlider'
import { VSnackbar } from 'vuetify/components/VSnackbar'
import { VSpeedDial } from 'vuetify/components/VSpeedDial'
import { VSwitch } from 'vuetify/components/VSwitch'
import { VTab, VTabs } from 'vuetify/components/VTabs'
import { VTextarea } from 'vuetify/components/VTextarea'
import { VTextField } from 'vuetify/components/VTextField'
import { VTooltip } from 'vuetify/components/VTooltip'
import { VWindow, VWindowItem } from 'vuetify/components/VWindow'
import { ClickOutside } from 'vuetify/directives/click-outside'
import { Tooltip } from 'vuetify/directives/tooltip'

const savedTheme = localStorage.getItem('user-theme') || 'light'

export default createVuetify({
  components: {
    VAlert,
    VAppBar,
    VAppBarNavIcon,
    VAppBarTitle,
    VAutocomplete,
    VAvatar,
    VBottomNavigation,
    VBtn,
    VBtnToggle,
    VCalendar,
    VCard,
    VCardActions,
    VCardText,
    VCardTitle,
    VCheckbox,
    VCol,
    VContainer,
    VDialog,
    VDivider,
    VForm,
    VIcon,
    VImg,
    VLayout,
    VList,
    VListItem,
    VMain,
    VMenu,
    VNavigationDrawer,
    VNumberInput,
    VProgressCircular,
    VProgressLinear,
    VRadio,
    VRadioGroup,
    VRow,
    VSelect,
    VSheet,
    VSlider,
    VSnackbar,
    VSpacer,
    VSpeedDial,
    VSwitch,
    VTab,
    VTabs,
    VTextarea,
    VTextField,
    VTooltip,
    VWindow,
    VWindowItem,
  },
  directives: { ClickOutside, Tooltip },
  theme: {
    defaultTheme: savedTheme,
  },
  icons: {
    defaultSet: 'mdi',
    aliases,
    sets: { mdi },
  },
})

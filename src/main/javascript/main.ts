import { createApp } from 'vue'
import App from './App.vue'
import vuetify from './plugins/vuetify'
import router from './router'
import i18n from './plugins/i18n'
import { createChatPinia } from './store'

createApp(App)
  .use(createChatPinia())
  .use(router)
  .use(vuetify)
  .use(i18n)
  .mount('#app')

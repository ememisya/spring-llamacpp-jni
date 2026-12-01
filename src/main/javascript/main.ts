import { createApp } from 'vue'
import App from './App.vue'
import vuetify from './plugins/vuetify'
import router from './router'
import i18n from './plugins/i18n'
import { store, key } from './store/index'
import { configureRequest } from './utils/request'

void configureRequest()
  .catch((error: unknown) => {
    console.warn(
      'Could not load frontend configuration. Using defaults.',
      error,
    )
  })
  .finally(() => {
    createApp(App)
      .use(store, key)
      .use(router)
      .use(vuetify)
      .use(i18n)
      .mount('#app')
  })

import './assets/main.css'

import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'vuetify/styles'
import '@mdi/font/css/materialdesignicons.css'
import { createVuetify } from 'vuetify'
import { de, en, es, fr, it } from 'vuetify/locale'

import App from './App.vue'
import router from './router'
import { applyLocale, getLocale, i18n } from './i18n'
import { emitter } from './emitter'
import { installDevHandle } from './devHandle'
import { installAndroidHiddenPause } from './services/androidHiddenPause'
import { installAndroidPreload } from './services/androidPreload'
import { themeOptions } from './plugins/theme'
import { initTheme, loadThemePreference, useAppearanceStore } from './stores/appearance'

// No components or directives here: vite-plugin-vuetify's autoImport adds
// each one a template uses. Registering `vuetify/components` wholesale put
// all of Vuetify (~830 KB) into the startup bundle, which the Android
// app's WebView parsed on every cold start.
const vuetify = createVuetify({
  theme: themeOptions(loadThemePreference()),
  // Only for the components that are handed the app's language through a
  // v-locale-provider (the log's calendar): the default stays English.
  locale: { messages: { de, en, es, fr, it } },
})

const app = createApp(App)

const pinia = createPinia()
app.use(pinia)
initTheme(vuetify.theme, useAppearanceStore(pinia))
app.use(router)
app.use(vuetify)
app.use(i18n)
app.config.globalProperties.$emitter = emitter
installAndroidHiddenPause(app)
installAndroidPreload()

if (import.meta.env.DEV) installDevHandle(app, pinia, router)

// Mounted once the language's words are here, so the first screen is not
// English for a moment. A failed load mounts in English all the same.
void applyLocale(getLocale()).finally(() => app.mount('#app'))

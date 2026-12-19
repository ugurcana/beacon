import '../assets/main.css'

import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'vuetify/styles'
import '@mdi/font/css/materialdesignicons.css'
import { createVuetify } from 'vuetify'

import PartyGuestApp from './PartyGuestApp.vue'
import { applyLocale, getLocale, i18n } from '../i18n'
import { emitter } from '../emitter'
import { beaconTheme } from '../plugins/theme'

// connect puts a fresh nonce into this meta tag for every page it serves
// and allows exactly that one inline <style> in its CSP (routes/party.py's
// _page_response) - the one Vuetify writes its theme into.
const cspNonce =
  document.querySelector<HTMLMetaElement>('meta[name="csp-nonce"]')?.content ?? undefined

const vuetify = createVuetify({
  theme: { ...beaconTheme, cspNonce },
})

const app = createApp(PartyGuestApp)
const pinia = createPinia()
app.use(pinia)
app.use(vuetify)
app.use(i18n)
// VisualizerBars reports reduced motion through the app's event bus.
app.config.globalProperties.$emitter = emitter
// After the guest's language has loaded, as in the app's own main.ts.
void applyLocale(getLocale()).finally(() => app.mount('#app'))

import { loadLocaleMessages, SUPPORTED_LOCALES } from '@/i18n'

// The app loads a language's words when it is first used; tests switch
// i18n.global.locale directly and expect them already there.
await Promise.all(SUPPORTED_LOCALES.map(loadLocaleMessages))

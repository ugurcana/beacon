import { createI18n } from 'vue-i18n'
import en from './locales/en'

export const SUPPORTED_LOCALES = ['de', 'en', 'es', 'fr', 'it'] as const
export type SupportedLocale = (typeof SUPPORTED_LOCALES)[number]

/** Base key only — the account-scoped read/write lives in
 * services/localeSetting.ts, which is where anything that needs a *stored*
 * language should go. This module deliberately knows nothing about
 * accounts: services/accountKey.ts imports stores/auth.ts, which reaches
 * stores/playback.ts, which imports this very module back — a static
 * import here would be a real circular import, and this module runs
 * createI18n() at load time. */
export const LOCALE_STORAGE_KEY = 'beacon.locale'

export function parseLocale(value: null | string): null | SupportedLocale {
  return value && SUPPORTED_LOCALES.includes(value as SupportedLocale)
    ? (value as SupportedLocale)
    : null
}

/** What the browser itself suggests — the fallback for an account that has
 * never picked a language, rather than whichever language the account
 * before it happened to pick. */
export function browserLocale(): SupportedLocale {
  return parseLocale(navigator.language.slice(0, 2)) ?? 'en'
}

/** Runs at module load, i.e. before Pinia exists, so it can only read the
 * un-namespaced key. That's fine and intentional: it just gets the app to
 * *a* sensible language for the login screen, and localeSetting.ts's
 * reloadLocaleForAccount() re-reads it account-scoped the moment login
 * resolves. */
function detectLocale(): SupportedLocale {
  return parseLocale(localStorage.getItem(LOCALE_STORAGE_KEY)) ?? browserLocale()
}

// Only English is in the startup bundle: it is the fallback, and each other
// language is ~140 KB of source that a phone would otherwise parse on every
// cold start to show none of it. The rest load when first asked for.
type LocaleMessages = typeof en
const LOADERS: Record<
  Exclude<SupportedLocale, 'en'>,
  () => Promise<{ default: LocaleMessages }>
> = {
  de: () => import('./locales/de'),
  es: () => import('./locales/es'),
  fr: () => import('./locales/fr'),
  it: () => import('./locales/it'),
}
const loaded = new Set<SupportedLocale>(['en'])

/** The language asked for last. getLocale() answers with it at once, so
 * the settings and the stored preference never wait on a download; the
 * page itself switches when the words have arrived. */
let wanted: SupportedLocale = detectLocale()

export const i18n = createI18n({
  legacy: true,
  globalInjection: true,
  locale: 'en',
  fallbackLocale: 'en',
  // Typed with every language, so locale may name one not yet loaded.
  messages: { en } as Partial<Record<SupportedLocale, LocaleMessages>>,
})

/** Makes a language's words available, for the page or for one call that
 * names its own locale (the phone remote's labels). */
export async function loadLocaleMessages(locale: SupportedLocale): Promise<void> {
  if (loaded.has(locale)) return
  const { default: messages } = await LOADERS[locale as Exclude<SupportedLocale, 'en'>]()
  i18n.global.setLocaleMessage(locale, messages)
  loaded.add(locale)
}

/** Switches the live language without remembering or syncing it — see
 * services/localeSetting.ts for the callers that also persist. Resolves
 * once the page shows it; a later call wins over one still loading. */
export async function applyLocale(locale: SupportedLocale): Promise<void> {
  wanted = locale
  try {
    await loadLocaleMessages(locale)
  } catch {
    // The chunk did not arrive (offline, or a redeploy removed it): stay in
    // the language on screen rather than claim one that is not there.
    if (wanted === locale) wanted = i18n.global.locale as unknown as SupportedLocale
    return
  }
  if (wanted !== locale) return
  // legacy:true means i18n.global is a Composer-like instance whose
  // `.locale` is a plain string, not a Ref (that's only the composition-mode shape).
  ;(i18n.global.locale as unknown as string) = locale
  document.documentElement.setAttribute('lang', locale)
}

export function getLocale(): SupportedLocale {
  return wanted
}

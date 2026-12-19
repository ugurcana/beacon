import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

// The test setup loads every language up front (__tests__/allLocales.ts);
// a fresh copy of the module starts as the app does, with English only.
async function freshI18n() {
  vi.resetModules()
  return import('@/i18n')
}

describe('languages loaded on demand', () => {
  beforeEach(() => localStorage.clear())
  afterEach(() => vi.doUnmock('@/i18n/locales/es'))

  it('answers with the new language at once and shows it once loaded', async () => {
    const { applyLocale, getLocale, i18n } = await freshI18n()
    const switching = applyLocale('de')
    expect(getLocale()).toBe('de')
    await switching
    expect(i18n.global.t('common.projectLink')).toBe('Beacon auf GitHub')
    expect(document.documentElement.getAttribute('lang')).toBe('de')
  })

  it('ends in the language asked for last when an earlier one arrives after it', async () => {
    const { applyLocale, getLocale, i18n, loadLocaleMessages } = await freshI18n()
    // French is here already, so the later switch lands before German does.
    await loadLocaleMessages('fr')
    const first = applyLocale('de')
    const second = applyLocale('fr')
    await Promise.all([first, second])
    expect(getLocale()).toBe('fr')
    expect(i18n.global.t('common.projectLink')).toBe('Beacon sur GitHub')
  })

  it('stays in the language on screen when one fails to load', async () => {
    vi.doMock('@/i18n/locales/es', () => {
      throw new Error('chunk gone')
    })
    const { applyLocale, getLocale, i18n } = await freshI18n()
    await applyLocale('es')
    expect(getLocale()).toBe('en')
    expect(i18n.global.t('common.projectLink')).toBe('Beacon on GitHub')
  })
})

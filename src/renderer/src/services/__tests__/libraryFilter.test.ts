import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { loadSelectedLibrary, selectedLibraryId, setSelectedLibrary } from '../libraryFilter'
import { useAuthStore } from '@/stores/auth'

function signIn(username: string): ReturnType<typeof useAuthStore> {
  const auth = useAuthStore()
  auth.serverType = 'subsonic'
  auth.serverUrl = 'https://music.example.com'
  auth.username = username
  auth.authenticated = true
  return auth
}

/** Which library the app shows, remembered per account and per device.
 * The interesting part is that "all libraries" is the absence of a value:
 * an install that never picks one has to keep behaving - and storing -
 * exactly as it did before the choice existed. */
describe('libraryFilter', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    selectedLibraryId.value = null
  })

  // Every test that breaks storage puts its spy back before it ends, and a
  // failing one must not leave it broken for the next file.
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('starts on all libraries', () => {
    expect(loadSelectedLibrary()).toBeNull()
  })

  it('reads back the library setSelectedLibrary() wrote', () => {
    setSelectedLibrary('mf-2')

    expect(loadSelectedLibrary()).toBe('mf-2')
    expect(selectedLibraryId.value).toBe('mf-2')
  })

  it('forgets the key when all libraries is picked again', () => {
    // No account in this test, so the key is the plain one.
    setSelectedLibrary('mf-2')
    expect(localStorage.getItem('beacon.libraryFilter')).toBe('mf-2')

    setSelectedLibrary(null)

    // Not stored as the string "null": absent is what "all libraries"
    // means, and what every earlier build already has.
    expect(localStorage.getItem('beacon.libraryFilter')).toBeNull()
    expect(loadSelectedLibrary()).toBeNull()
    expect(selectedLibraryId.value).toBeNull()
  })

  it('keeps two accounts on the same device apart', () => {
    const auth = signIn('alice')
    setSelectedLibrary('alice-folder')

    auth.username = 'bob'
    // Reading for bob must not find alice's choice - and must not move it
    // to the unscoped key either (see accountScopedKey's migration).
    expect(loadSelectedLibrary()).toBeNull()
    setSelectedLibrary('bob-folder')

    auth.username = 'alice'
    expect(loadSelectedLibrary()).toBe('alice-folder')
  })

  it('still applies the choice when storage refuses to write', () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('QuotaExceededError')
    })

    setSelectedLibrary('mf-2')

    expect(selectedLibraryId.value).toBe('mf-2')
    vi.restoreAllMocks()
  })

  it('reads as all libraries when storage is unavailable', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('blocked')
    })

    expect(loadSelectedLibrary()).toBeNull()
    vi.restoreAllMocks()
  })
})

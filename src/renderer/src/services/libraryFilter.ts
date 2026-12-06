/** Which of the media server's libraries ("music folders") the app shows,
 * or null for all of them.
 *
 * Navidrome can hold several libraries, each with its own catalog. Most
 * installs only have one, so "all libraries" has to stay the default and
 * look exactly as it always did - nothing is sent, and nothing is cached
 * differently, until somebody picks one. Device-local and account-scoped
 * like every other setting of that kind (see services/accountKey.ts): it
 * belongs to the person signed in, on this device, not to the server. */

import { ref } from 'vue'
import { accountScopedKey } from '@/services/accountKey'

const STORAGE_KEY = 'beacon.libraryFilter'

/** The selection everything else reads: the media client adds it to its
 * requests, the library store puts it in its cache keys, and the similar-
 * songs fallback filters by it. A ref because the playback actions read it
 * long after a switch, and because whatever offers the choice has to show
 * what is actually selected.
 *
 * Reading storage at module evaluation is best-effort. This module is part
 * of an import cycle (services/subsonic/client.ts imports it, it needs the
 * account key, and that needs the auth store, which imports the client), and
 * the renderer's modules are all evaluated before main.ts installs Pinia -
 * so this line normally runs with nothing to answer: the catch in
 * loadSelectedLibrary() returns null, which is also the right value before
 * anybody is signed in. The library store's applyStoredLibrary() re-reads
 * it on every account change, and that is when the real value becomes
 * available. */
export const selectedLibraryId = ref<string | null>(loadSelectedLibrary())

/** The stored selection, or null for all libraries. */
export function loadSelectedLibrary(): string | null {
  try {
    return localStorage.getItem(accountScopedKey(STORAGE_KEY)) || null
  } catch {
    // Storage unavailable (private mode, blocked site data), or no Pinia yet
    // (see selectedLibraryId's comment) - either way there is nothing
    // remembered, so all libraries is the right answer.
    return null
  }
}

/** Remembers `id` for this account, or forgets it for null (all libraries).
 * The ref is updated even when storage refuses the write, so the choice
 * still applies to this session. */
export function setSelectedLibrary(id: string | null): void {
  selectedLibraryId.value = id
  try {
    if (id === null) {
      localStorage.removeItem(accountScopedKey(STORAGE_KEY))
    } else {
      localStorage.setItem(accountScopedKey(STORAGE_KEY), id)
    }
  } catch {
    // The switching still works for this session; it just won't survive a
    // reload. Not worth surfacing.
  }
}

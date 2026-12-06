import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { flushPromises } from '@vue/test-utils'
import { useLibraryStore } from '../library'
import {
  loadSelectedLibrary,
  selectedLibraryId,
  setSelectedLibrary,
} from '@/services/libraryFilter'
import { writeLibraryField } from '@/services/library/libraryCacheStore'
import type { SubsonicClient } from '@/services/subsonic/client'
import type { Album, Artist } from '@/types/library'

// The cache lives in IndexedDB (services/library/libraryCacheStore.ts), which
// jsdom has none of — stood in for by a plain map, same as library.cache.test.ts
// does. What this file is about is the *key* each record is written under.
const cache = vi.hoisted(
  () => new Map<string, { items: unknown[]; fetchedAt: number; schema?: number }>(),
)

vi.mock('@/services/library/libraryCacheStore', () => ({
  LEGACY_CACHE_KEY: 'beacon.library-cache',
  readLibraryField: vi.fn(async (key: string) => cache.get(key) ?? null),
  writeLibraryField: vi.fn((key: string, items: unknown[], fetchedAt = Date.now(), schema = 1) => {
    try {
      cache.set(key, { items: structuredClone(items), fetchedAt, schema })
    } catch {
      // DataCloneError - the real store logs it and moves on.
    }
  }),
  clearLibraryFields: vi.fn((keys: string[]) => {
    for (const key of keys) cache.delete(key)
  }),
  clearLibraryFieldsWithPrefix: vi.fn((prefix: string) => {
    for (const key of cache.keys()) if (key.startsWith(prefix)) cache.delete(key)
  }),
}))

function makeAlbum(id: string): Album {
  return {
    id,
    name: `Album ${id}`,
    artist: 'Test Artist',
    artistId: 'artist-1',
    coverArtId: null,
    songCount: 1,
    duration: 180,
    year: 2024,
    genre: null,
    starred: false,
    rating: 0,
    songs: [],
  }
}

function makeArtist(id: string): Artist {
  return {
    id,
    name: `Artist ${id}`,
    albumCount: 1,
    coverArtId: null,
    imageUrl: null,
    starred: false,
    rating: 0,
    albums: [],
  }
}

function stubClient(
  overrides: Record<string, unknown> = {},
): Record<string, ReturnType<typeof vi.fn>> {
  const client = {
    getArtists: vi.fn().mockResolvedValue([makeArtist('a1')]),
    getAlbumList2: vi.fn().mockResolvedValue([makeAlbum('al1')]),
    getStarred2: vi.fn().mockResolvedValue({ artists: [], albums: [], songs: [] }),
    getPlaylists: vi.fn().mockResolvedValue([]),
    ...overrides,
  } as Record<string, ReturnType<typeof vi.fn>>
  vi.spyOn(useLibraryStore(), 'client').mockReturnValue(client as unknown as SubsonicClient)
  return client
}

/** The key writeLibraryField() was actually called with, per field. */
function keysWritten(): string[] {
  return vi.mocked(writeLibraryField).mock.calls.map(([key]) => key)
}

describe('library selection', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    cache.clear()
    selectedLibraryId.value = null
    vi.restoreAllMocks()
    // vi.fn() in the mock factory keeps its call history across tests;
    // only spies are reset by restoreAllMocks().
    vi.mocked(writeLibraryField).mockClear()
  })

  describe('cache keys', () => {
    it('appends the selected library to every field but playlists', async () => {
      const library = useLibraryStore()
      selectedLibraryId.value = 'mf-2'
      stubClient()

      await library.fetchArtists()
      await library.fetchAlbums()
      await library.fetchPlaylists(true)

      // Each selection's catalog is a different subset of the same server's
      // ids, so keeping them under one record would overwrite both.
      expect(keysWritten()).toEqual(['artists::lib=mf-2', 'albums::lib=mf-2', 'playlists'])
    })

    it('keeps the all-libraries keys exactly as they were', async () => {
      // The other half of the point: nobody who never picks a library has
      // anything migrated or refetched.
      const library = useLibraryStore()
      stubClient()

      await library.fetchArtists()

      expect(keysWritten()).toEqual(['artists'])
    })
  })

  describe('fetchMusicFolders', () => {
    it('falls back to all libraries when the picked one is gone', async () => {
      const library = useLibraryStore()
      stubClient({ getMusicFolders: vi.fn().mockResolvedValue([{ id: '1', name: 'Music' }]) })
      selectedLibraryId.value = 'deleted'

      await library.fetchMusicFolders()

      expect(selectedLibraryId.value).toBeNull()
    })

    it('keeps a selection the server still has', async () => {
      const library = useLibraryStore()
      stubClient({
        getMusicFolders: vi.fn().mockResolvedValue([
          { id: '1', name: 'Music' },
          { id: '2', name: 'Audiobooks' },
        ]),
      })
      selectedLibraryId.value = '2'

      await library.fetchMusicFolders()

      expect(selectedLibraryId.value).toBe('2')
      expect(library.musicFolders).toHaveLength(2)
    })

    // A bridge that has no such call answers with none: not "the library
    // is gone", so the selection stays.
    it('keeps the selection when the server lists no libraries at all', async () => {
      const library = useLibraryStore()
      stubClient({ getMusicFolders: vi.fn().mockResolvedValue([]) })
      selectedLibraryId.value = '2'

      await library.fetchMusicFolders()

      expect(selectedLibraryId.value).toBe('2')
    })
  })

  // The setting is only readable once the account is known, which can be
  // after the first lists were loaded for "all libraries".
  describe('applyStoredLibrary', () => {
    it('reloads what was loaded before the stored selection was known', async () => {
      const library = useLibraryStore()
      const client = stubClient()
      setSelectedLibrary('mf-2')
      selectedLibraryId.value = null
      library.albums = [makeAlbum('from-all-libraries')]

      library.applyStoredLibrary()
      await flushPromises()

      expect(selectedLibraryId.value).toBe('mf-2')
      expect(library.albums.map((album) => album.id)).toEqual(['al1'])
      expect(client.getAlbumList2).toHaveBeenCalled()
    })

    it('only takes up the selection when nothing is loaded yet', () => {
      const library = useLibraryStore()
      const client = stubClient()
      setSelectedLibrary('mf-2')
      selectedLibraryId.value = null

      library.applyStoredLibrary()

      expect(selectedLibraryId.value).toBe('mf-2')
      expect(client.getAlbumList2).not.toHaveBeenCalled()
    })
  })

  describe('switchLibrary', () => {
    it('resets the per-library state and refetches what the app shows', async () => {
      const library = useLibraryStore()
      const client = stubClient()
      library.albums = [makeAlbum('previous')]
      library.artists = [makeArtist('previous')]
      library.allSongs = []

      await library.switchLibrary('mf-2')

      expect(selectedLibraryId.value).toBe('mf-2')
      expect(library.albums.map((album) => album.id)).toEqual(['al1'])
      expect(library.artists.map((artist) => artist.id)).toEqual(['a1'])
      expect(client.getAlbumList2).toHaveBeenCalled()
      expect(client.getArtists).toHaveBeenCalled()
      expect(client.getStarred2).toHaveBeenCalled()
      // And it is remembered, so the next start opens on it.
      expect(loadSelectedLibrary()).toBe('mf-2')
    })

    it('does nothing when the same library is picked again', async () => {
      const library = useLibraryStore()
      const client = stubClient({ getAlbumList2: vi.fn().mockResolvedValue([]) })
      library.albums = [makeAlbum('kept')]
      selectedLibraryId.value = 'mf-2'

      await library.switchLibrary('mf-2')

      expect(library.albums.map((album) => album.id)).toEqual(['kept'])
      expect(client.getAlbumList2).not.toHaveBeenCalled()
    })

    it('drops an album fetch the previous selection had in flight', async () => {
      // Switching while the album list is still pages away is the ordinary
      // case on a large library. Its answer belongs to the library that
      // asked, and must not fill in this one — nor be cached as this one.
      const library = useLibraryStore()
      const page = (prefix: string) =>
        Array.from({ length: 500 }, (_, i) => makeAlbum(`${prefix}-${i}`))
      let releasePrevious = (_albums: Album[]): void => {}
      const previousPage = new Promise<Album[]>((resolve) => {
        releasePrevious = resolve
      })
      let calls = 0
      stubClient({
        getAlbumList2: vi.fn(async (_type: string, _size: number, offset: number) => {
          if (offset > 0) return []
          calls++
          return calls === 1 ? previousPage : page('current')
        }),
      })

      const staleFetch = library.fetchAlbums()
      await flushPromises()

      await library.switchLibrary('mf-2')
      // Only now does the previous selection's first page arrive.
      releasePrevious(page('stale'))
      await staleFetch
      await flushPromises()

      expect(library.albums.map((album) => album.id)).toEqual(
        Array.from({ length: 500 }, (_, i) => `current-${i}`),
      )
      // The stale page had captured "all libraries", so its guard is what
      // keeps it out of that record — and out of the new selection's state.
      expect(cache.has('albums')).toBe(false)
      expect(keysWritten()).not.toContain('albums')
      expect(cache.get('albums::lib=mf-2')?.items).toHaveLength(500)
    })
  })
})

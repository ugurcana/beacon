import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useLibraryStore } from '../library'
import { fetchSimilarSongs } from '../playback/shared'
import { selectedLibraryId } from '@/services/libraryFilter'
import type { SubsonicClient } from '@/services/subsonic/client'
import type { Album } from '@/types/library'
import { makeSong } from './fixtures'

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

function stubSimilar(songs: ReturnType<typeof makeSong>[]): void {
  vi.spyOn(useLibraryStore(), 'client').mockReturnValue({
    getSimilarSongs2: vi.fn().mockResolvedValue({ songs, plexPassRequired: false }),
  } as unknown as SubsonicClient)
}

/** getSimilarSongs2() also describes the library the album list shows, so a
 * selected library has to narrow it — Navidrome's recommendation engine
 * ignores `musicFolderId` on the call itself. */
describe('similar songs and the library selection', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    selectedLibraryId.value = null
    vi.restoreAllMocks()
  })

  it('drops songs from another library', async () => {
    selectedLibraryId.value = 'mf-2'
    useLibraryStore().albums = [makeAlbum('in-library')]
    stubSimilar([
      makeSong('mine', { albumId: 'in-library' }),
      makeSong('foreign', { albumId: 'other' }),
    ])

    const { songs } = await fetchSimilarSongs('seed')

    expect(songs.map((song) => song.id)).toEqual(['mine'])
  })

  it('keeps everything on all libraries', async () => {
    useLibraryStore().albums = [makeAlbum('in-library')]
    stubSimilar([
      makeSong('mine', { albumId: 'in-library' }),
      makeSong('foreign', { albumId: 'other' }),
    ])

    const { songs } = await fetchSimilarSongs('seed')

    expect(songs.map((song) => song.id)).toEqual(['mine', 'foreign'])
  })

  it('keeps everything while the album list is not loaded yet', async () => {
    // Empty means "not known yet", not "a library with no albums" —
    // filtering here would silence the radio just after a switch.
    selectedLibraryId.value = 'mf-2'
    useLibraryStore().albums = []
    stubSimilar([makeSong('foreign', { albumId: 'other' })])

    const { songs } = await fetchSimilarSongs('seed')

    expect(songs.map((song) => song.id)).toEqual(['foreign'])
  })
})

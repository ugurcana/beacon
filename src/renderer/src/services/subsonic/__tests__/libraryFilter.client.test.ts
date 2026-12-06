import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { SubsonicClient } from '../client'
import { selectedLibraryId } from '@/services/libraryFilter'

const client = new SubsonicClient('http://connect:8080', 'u=bob&t=abc&s=xyz', 'tok', 'sess')

/** Answers every request with `body`, remembering the URLs it was asked for
 * — the query string is the whole subject here. */
function stubResponse(body: unknown = { 'subsonic-response': { status: 'ok' } }) {
  const urls: string[] = []
  const fetchMock = vi.fn(async (url: string) => {
    urls.push(url)
    return { ok: true, json: async () => body }
  })
  vi.stubGlobal('fetch', fetchMock)
  return {
    fetchMock,
    lastUrl: (): URL => new URL(urls.at(-1)!),
  }
}

/** A selected library narrows the list and search calls through Subsonic's
 * `musicFolderId`, and only those: the id-based calls have to keep working
 * for things that are already queued, in a playlist or open in a tab. */
describe('SubsonicClient library filter', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    selectedLibraryId.value = null
  })

  afterEach(() => {
    vi.unstubAllGlobals()
    selectedLibraryId.value = null
  })

  it('narrows album lists to the selected library', async () => {
    selectedLibraryId.value = 'mf-2'
    const { fetchMock, lastUrl } = stubResponse({
      'subsonic-response': { status: 'ok', albumList2: {} },
    })

    await client.getAlbumList2()

    expect(fetchMock).toHaveBeenCalledOnce()
    expect(lastUrl().searchParams.get('musicFolderId')).toBe('mf-2')
  })

  it('narrows searches to the selected library', async () => {
    selectedLibraryId.value = 'mf-2'
    const { lastUrl } = stubResponse({
      'subsonic-response': { status: 'ok', searchResult3: {} },
    })

    await client.search3('moon')

    expect(lastUrl().searchParams.get('musicFolderId')).toBe('mf-2')
  })

  it('leaves id-based calls alone', async () => {
    // A song or album already in a queue, a playlist or a link names its own
    // id - filtering it would make it vanish depending on what is selected.
    selectedLibraryId.value = 'mf-2'
    const { lastUrl } = stubResponse({
      'subsonic-response': {
        status: 'ok',
        album: { id: 'al-1', name: 'Album', songCount: 0, duration: 0 },
      },
    })

    await client.getAlbum('al-1')

    const url = lastUrl()
    expect(url.searchParams.get('musicFolderId')).toBeNull()
    expect(url.searchParams.get('id')).toBe('al-1')
  })

  it('sends nothing at all on all libraries', async () => {
    const { lastUrl } = stubResponse({
      'subsonic-response': { status: 'ok', albumList2: {} },
    })

    await client.getAlbumList2()

    expect(lastUrl().searchParams.get('musicFolderId')).toBeNull()
  })

  it('lets an explicit musicFolderId win over the selection', async () => {
    // The selection is applied in the private get() funnel, which asks the
    // params first - so a caller that named a folder keeps its own value
    // rather than having it overwritten.
    selectedLibraryId.value = 'mf-2'
    const { lastUrl } = stubResponse({
      'subsonic-response': { status: 'ok', albumList2: {} },
    })
    const get = (
      client as unknown as {
        get(endpoint: string, extra: Record<string, string>): Promise<unknown>
      }
    ).get.bind(client)

    await get('getAlbumList2.view', { type: 'newest', musicFolderId: 'mf-9' })

    expect(lastUrl().searchParams.get('musicFolderId')).toBe('mf-9')
  })

  it('maps music folders, and turns their numeric ids into strings', async () => {
    // Navidrome sends `id` as a number; every other id in this client is a
    // string, and `musicFolderId` has to be the same value.
    stubResponse({
      'subsonic-response': {
        status: 'ok',
        musicFolders: {
          musicFolder: [
            { id: 0, name: 'Main' },
            { id: 3, name: 'Audiobooks' },
          ],
        },
      },
    })

    await expect(client.getMusicFolders()).resolves.toEqual([
      { id: '0', name: 'Main' },
      { id: '3', name: 'Audiobooks' },
    ])
  })

  it('offers no folders when the call cannot be answered', async () => {
    // The Jellyfin and Plex bridges may not implement it - that is "nothing
    // to pick from", not a failure to report.
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({ ok: false, status: 404, json: async () => ({}) })),
    )

    await expect(client.getMusicFolders()).resolves.toEqual([])
  })
})

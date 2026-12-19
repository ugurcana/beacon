import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive, nextTick } from 'vue'

// Fresh for each test: the watchers an earlier test started stay on its
// own object instead of reporting this test's changes as well.
function freshPlayback() {
  return reactive({
    currentSong: null as {
      id: string
      title: string
      artist: string
      album: string
      duration: number
      coverArtId: string
      starred: boolean
    } | null,
    radioStation: null as { name: string; homePageUrl?: string | null } | null,
    duration: 0,
    localPosition: 0,
    isPlaying: false,
    hasNext: false,
    hasPrevious: false,
    radioGroupActive: false,
    playPrevious: vi.fn(),
    playNext: vi.fn(),
    seek: vi.fn(),
    togglePlay: vi.fn(),
  })
}
let playback = freshPlayback()

vi.mock('@/stores/playback', () => ({
  usePlaybackStore: () =>
    // The code watches $state; the fake is reactive, so changing it is
    // what notifies, after a tick.
    Object.assign(playback, { $state: playback }),
}))
const radioMeta = {
  nowPlaying: null as string | null,
  coverUrl: null as string | null,
}
let notifyRadio: () => void = () => {}
vi.mock('@/stores/radioMetadata', () => ({
  useRadioMetadataStore: () =>
    Object.assign(radioMeta, {
      $subscribe: (callback: () => void) => {
        notifyRadio = callback
      },
    }),
}))
const capabilities = { favorites: true }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({ apiUrl: '/api', connectToken: 'tok', sessionId: 'sess', capabilities }),
}))
const toggleFavorite = vi.fn().mockResolvedValue(undefined)
vi.mock('@/stores/library', () => ({
  useLibraryStore: () => ({
    client: () => ({ coverArtUrl: () => '/rest/getCoverArt.view?id=1' }),
    toggleFavorite,
  }),
}))
vi.mock('@/services/platform', () => ({ isAndroidApp: () => true }))

const bridge = {
  setMetadata: vi.fn(),
  setAvailableCommands: vi.fn(),
}

async function start() {
  vi.resetModules()
  const remote = await import('@/services/androidRemote')
  const { initMediaSession } = await import('@/services/mediaSession')
  initMediaSession()
  return remote
}

beforeEach(() => {
  playback = freshPlayback()
  vi.clearAllMocks()
  window.BeaconAndroid = bridge as unknown as Window['BeaconAndroid']
  Object.assign(playback, {
    currentSong: {
      id: 'song-1',
      title: 'A song',
      artist: 'An artist',
      album: 'An album',
      duration: 240,
      coverArtId: 'cover-1',
      starred: false,
    },
    radioStation: null,
    duration: 240,
    isPlaying: true,
    hasNext: true,
    hasPrevious: false,
    radioGroupActive: false,
  })
  Object.assign(radioMeta, { nowPlaying: null, coverUrl: null })
  capabilities.favorites = true
  bridge.setMetadata.mockClear()
  bridge.setAvailableCommands.mockClear()
})

function lastMetadata(): Record<string, unknown> {
  return JSON.parse(bridge.setMetadata.mock.calls.at(-1)![0] as string)
}

describe('radio artwork on the Android notification', () => {
  beforeEach(() => {
    Object.assign(playback, {
      currentSong: null,
      radioStation: { name: 'A station', homePageUrl: 'https://station.example' },
    })
  })

  it('shows the station logo through connect while no track cover is known', async () => {
    await start()
    const artwork = String(lastMetadata().artworkUrl)
    expect(artwork.startsWith('/api/radio-favicon?')).toBe(true)
    expect(artwork).toContain('token=tok')
  })

  it('switches to the track cover, with its session, when the station sends one', async () => {
    await start()
    radioMeta.nowPlaying = 'Artist - Title'
    radioMeta.coverUrl = '/radio-metadata/cover?v=abc'
    notifyRadio()
    expect(lastMetadata()).toMatchObject({
      artist: 'Artist - Title',
      artworkUrl: '/api/radio-metadata/cover?v=abc&token=tok&session=sess',
    })
  })
})

afterEach(() => {
  delete window.BeaconAndroid
  vi.restoreAllMocks()
})

describe('Android media session', () => {
  it('sends the current track and its server-side artwork to the native session', async () => {
    await start()

    const metadata = JSON.parse(bridge.setMetadata.mock.calls.at(-1)![0])
    expect(metadata).toMatchObject({
      title: 'A song',
      artist: 'An artist',
      album: 'An album',
      artworkUrl: '/rest/getCoverArt.view?id=1',
      duration: 240,
      isLive: false,
    })
  })

  it('tells the notification which skip buttons exist, following the store', async () => {
    await start()

    expect(JSON.parse(bridge.setAvailableCommands.mock.calls.at(-1)![0])).toEqual({
      next: true,
      previous: false,
      seek: true,
    })

    playback.hasNext = false
    playback.hasPrevious = true
    await nextTick()

    expect(JSON.parse(bridge.setAvailableCommands.mock.calls.at(-1)![0])).toEqual({
      next: false,
      previous: true,
      seek: true,
    })
  })

  it('withdraws skip and seek for a single radio station', async () => {
    playback.currentSong = null
    playback.radioStation = { name: 'A station' }
    playback.hasNext = false
    playback.hasPrevious = false
    playback.radioGroupActive = false

    await start()

    expect(JSON.parse(bridge.setAvailableCommands.mock.calls.at(-1)![0])).toEqual({
      next: false,
      previous: false,
      seek: false,
    })
  })

  it('routes native buttons through the same store actions as the browser handlers', async () => {
    const remote = await start()

    playback.isPlaying = true
    remote.dispatchAndroidRemote({ action: 'pause' })
    playback.isPlaying = false
    remote.dispatchAndroidRemote({ action: 'play' })
    playback.isPlaying = true
    remote.dispatchAndroidRemote({ action: 'next' })
    remote.dispatchAndroidRemote({ action: 'previous' })
    remote.dispatchAndroidRemote({ action: 'seek', position: 91 })

    expect(playback.togglePlay).toHaveBeenCalledTimes(2)
    expect(playback.playNext).toHaveBeenCalled()
    expect(playback.playPrevious).toHaveBeenCalled()
    expect(playback.seek).toHaveBeenCalledWith(91)
  })

  it('uses togglePlay for a toggle button', async () => {
    const remote = await start()

    remote.dispatchAndroidRemote({ action: 'toggle', position: 12 })

    expect(playback.togglePlay).toHaveBeenCalled()
  })

  it('gives the notification a heart that follows the song', async () => {
    await start()
    expect(lastMetadata().favorite).toBe(false)

    playback.currentSong!.starred = true
    await nextTick()

    expect(lastMetadata().favorite).toBe(true)
  })

  it('leaves the heart out for a station and on a server without favorites', async () => {
    capabilities.favorites = false
    await start()
    expect(lastMetadata().favorite).toBeNull()

    capabilities.favorites = true
    playback.currentSong = null
    playback.radioStation = { name: 'A station' }
    await nextTick()
    expect(lastMetadata().favorite).toBeNull()
  })

  it('favorites the playing song from the notification heart', async () => {
    const remote = await start()
    const song = playback.currentSong

    remote.dispatchAndroidRemote({ action: 'favorite' })

    expect(toggleFavorite).toHaveBeenCalledWith('song', song)
  })

  it('ignores the heart while a station plays', async () => {
    playback.currentSong = null
    playback.radioStation = { name: 'A station' }
    const remote = await start()

    remote.dispatchAndroidRemote({ action: 'favorite' })

    expect(toggleFavorite).not.toHaveBeenCalled()
  })

  it('clears the native metadata when nothing is playing', async () => {
    playback.currentSong = null
    playback.radioStation = null

    await start()

    expect(bridge.setMetadata).toHaveBeenLastCalledWith('{}')
  })

  it('never registers browser media-session handlers', async () => {
    const setActionHandler = vi.fn()
    Object.defineProperty(navigator, 'mediaSession', {
      configurable: true,
      value: { setActionHandler, metadata: null, playbackState: 'none' },
    })

    await start()

    expect(setActionHandler).not.toHaveBeenCalled()
  })
})

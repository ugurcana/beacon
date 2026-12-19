import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive, nextTick } from 'vue'

// Fresh for each test: the watchers an earlier test started stay on its
// own object instead of reporting this test's changes as well.
function freshPlayback() {
  return reactive({
    currentSong: null as { id: string; title: string } | null,
    radioStation: null as { name: string } | null,
    duration: 0,
    localPosition: 0,
    isPlaying: false,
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
vi.mock('@/stores/radioMetadata', () => ({ useRadioMetadataStore: () => ({ nowPlaying: null }) }))
vi.mock('@/stores/library', () => ({
  useLibraryStore: () => ({ client: () => ({ coverArtUrl: () => null }) }),
}))

let now = 0
const setPositionState = vi.fn()

async function start(): Promise<void> {
  vi.resetModules()
  const { initMediaSession } = await import('@/services/mediaSession')
  initMediaSession()
}

async function tick(seconds: number, position: number): Promise<void> {
  now += seconds * 1000
  playback.localPosition = position
  await nextTick()
}

beforeEach(() => {
  playback = freshPlayback()
  now = 0
  vi.spyOn(performance, 'now').mockImplementation(() => now)
  vi.stubGlobal('MediaMetadata', class {})
  Object.defineProperty(navigator, 'mediaSession', {
    configurable: true,
    value: { setActionHandler: vi.fn(), setPositionState, metadata: null, playbackState: 'none' },
  })
  Object.assign(playback, {
    currentSong: { id: 'a', title: 'A' },
    radioStation: null,
    duration: 240,
    localPosition: 0,
    isPlaying: true,
  })
  setPositionState.mockClear()
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe('lock-screen position', () => {
  it("tells the OS the track's length, which a transcode's element never reports", async () => {
    await start()

    expect(setPositionState).toHaveBeenLastCalledWith({
      duration: 240,
      position: 0,
      playbackRate: 1,
    })
  })

  it('leaves ordinary playback to the OS to extrapolate', async () => {
    await start()
    await tick(1, 1)
    await tick(1, 2)
    await tick(0.25, 2.25)

    expect(setPositionState).toHaveBeenCalledTimes(1)
  })

  it('reports a seek', async () => {
    await start()
    await tick(1, 90)

    expect(setPositionState).toHaveBeenLastCalledWith({
      duration: 240,
      position: 90,
      playbackRate: 1,
    })
  })

  it('reports pausing, so a paused position is not extrapolated onwards', async () => {
    await start()
    await tick(1, 1)
    playback.isPlaying = false
    await tick(0.5, 1.5)
    await tick(5, 1.5)

    expect(setPositionState).toHaveBeenCalledTimes(2)
    expect(setPositionState).toHaveBeenLastCalledWith({
      duration: 240,
      position: 1.5,
      playbackRate: 1,
    })
  })

  it('reports the next track', async () => {
    await start()
    playback.currentSong = { id: 'b', title: 'B' }
    playback.duration = 180
    await tick(0, 0)

    expect(setPositionState).toHaveBeenLastCalledWith({
      duration: 180,
      position: 0,
      playbackRate: 1,
    })
  })

  it('clears it for a station, which has no length', async () => {
    await start()
    playback.currentSong = null
    playback.radioStation = { name: 'Station' }
    await nextTick()

    expect(setPositionState).toHaveBeenLastCalledWith()
  })

  it('keeps a position past the known length inside it, which the OS would reject', async () => {
    await start()
    await tick(1, 245)

    expect(setPositionState).toHaveBeenLastCalledWith({
      duration: 240,
      position: 240,
      playbackRate: 1,
    })
  })

  it('does not break the other controls on a browser without it', async () => {
    Object.defineProperty(navigator, 'mediaSession', {
      configurable: true,
      value: { setActionHandler: vi.fn(), metadata: null, playbackState: 'none' },
    })

    await expect(start()).resolves.toBeUndefined()
    expect(navigator.mediaSession.playbackState).toBe('playing')
  })
})

describe('lock-screen controls', () => {
  async function startAndReassert(): Promise<ReturnType<typeof vi.fn>> {
    vi.resetModules()
    const { initMediaSession, reassertActionHandlers } = await import('@/services/mediaSession')
    initMediaSession()
    const setActionHandler = vi.mocked(navigator.mediaSession.setActionHandler)
    setActionHandler.mockClear()
    reassertActionHandlers()
    return setActionHandler
  }

  function registered(setActionHandler: ReturnType<typeof vi.fn>): Record<string, unknown> {
    return Object.fromEntries(
      setActionHandler.mock.calls.map(([action, handler]) => [action, handler]),
    )
  }

  it('registers previous/next and the rest again once sound starts', async () => {
    const handlers = registered(await startAndReassert())

    for (const action of ['play', 'pause', 'previoustrack', 'nexttrack', 'seekto']) {
      expect(handlers[action]).toBeTypeOf('function')
    }
  })

  it('keeps previous/next withdrawn for a station', async () => {
    playback.radioStation = { name: 'Station' }

    const handlers = registered(await startAndReassert())

    expect(handlers.nexttrack).toBeNull()
    expect(handlers.play).toBeTypeOf('function')
  })

  it('still reaches the queue from a handler registered again', async () => {
    const handlers = registered(await startAndReassert())

    ;(handlers.nexttrack as () => void)()

    expect(playback.playNext).toHaveBeenCalled()
  })
})

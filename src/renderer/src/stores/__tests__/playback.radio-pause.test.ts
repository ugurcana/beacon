import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { getAudioEngine } from '@/services/audioEngine'
import * as radioMetadata from '@/services/connect/radioMetadata'
import { usePlaybackStore } from '../playback'
import { useRadioSettingsStore } from '../radioSettings'
import { useRadioMetadataStore } from '../radioMetadata'
import { makeSong } from './fixtures'

/** Pausing a station is stopping it.
 *
 * Radio is live: a paused `<audio>` element is not a paused station. In
 * relayed mode the backend goes on fetching the station for the element
 * that is still connected (in direct mode, the element goes on downloading
 * it itself), and either way the station's own server counts that as a
 * listener for as long as the app sits there. See pauseLocalRadio() and
 * routes/playback.py's /pause.
 */

vi.mock('@/services/audioEngine', () => ({ getAudioEngine: vi.fn() }))
vi.mock('@/services/connect/radio', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/services/connect/radio')>()
  return { ...actual, resolveRadioStreamUrl: vi.fn(async (url: string) => url) }
})
vi.mock('@/services/connect/radioMetadata', () => ({
  startRadioMetadataWatch: vi.fn(),
  stopRadioMetadataWatch: vi.fn(),
  fetchRadioMetadata: vi.fn().mockResolvedValue(null),
  fetchRadioTitleHistory: vi.fn().mockResolvedValue([]),
  RADIO_TITLE_PAGE_SIZE: 200,
}))

const station = {
  id: 'r1',
  name: 'Chill FM',
  streamUrl: 'https://stream.example/chill',
  homePageUrl: null,
}

/** The shared <audio> wrapper, stubbed down to what the store drives — see
 * services/__tests__/audioEngine.test.ts for the engine's own behaviour. */
interface FakeEngine {
  playFrom: ReturnType<typeof vi.fn>
  playLive: ReturnType<typeof vi.fn>
  play: ReturnType<typeof vi.fn>
  load: ReturnType<typeof vi.fn>
  pause: ReturnType<typeof vi.fn>
  resume: ReturnType<typeof vi.fn>
  stop: ReturnType<typeof vi.fn>
  setVolume: ReturnType<typeof vi.fn>
  setReplayGain: ReturnType<typeof vi.fn>
  setEqualizer: ReturnType<typeof vi.fn>
  bufferedAhead: number
  hasEnded: boolean
  failed: boolean
}

function fakeEngine(): FakeEngine {
  return {
    playFrom: vi.fn(),
    playLive: vi.fn(),
    play: vi.fn(),
    load: vi.fn(),
    pause: vi.fn(),
    resume: vi.fn(),
    stop: vi.fn(),
    setVolume: vi.fn(),
    setReplayGain: vi.fn(),
    setEqualizer: vi.fn(),
    bufferedAhead: 0,
    hasEnded: false,
    failed: false,
  }
}

let engine: FakeEngine

describe('pausing a local station', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    engine = fakeEngine()
    vi.mocked(getAudioEngine).mockReturnValue(
      engine as unknown as ReturnType<typeof getAudioEngine>,
    )
  })

  it('releases the element instead of merely pausing it, in relayed mode', async () => {
    // .pause() keeps the source loaded and its connection open, so the
    // relay goes on being read (and the station goes on being fetched).
    // stop() drops the src and the reconnect ladder with it.
    const playback = usePlaybackStore()
    await playback.playRadioStation(station)
    engine.stop.mockClear()

    await playback.togglePlay()

    expect(engine.stop).toHaveBeenCalledOnce()
    expect(engine.pause).not.toHaveBeenCalled()
    expect(playback.isPlaying).toBe(false)
  })

  it('tells the backend, which ends the relay the station was fetched through', async () => {
    const playback = usePlaybackStore()
    await playback.playRadioStation(station)

    await playback.togglePlay()

    // The same call a stop makes: with no cast device in the picture it is
    // what tears the relay down (see routes/radio.py's /radio-metadata/stop).
    expect(radioMetadata.stopRadioMetadataWatch).toHaveBeenCalledOnce()
  })

  it('stops the title-only watch as well, in direct mode', async () => {
    // Straight from the station, nothing but that watch and the element
    // itself are connected to it — both have to go.
    useRadioSettingsStore().castDirectly = true
    const playback = usePlaybackStore()
    await playback.playRadioStation(station)
    expect(radioMetadata.startRadioMetadataWatch).toHaveBeenCalledOnce()

    await playback.togglePlay()

    expect(engine.stop).toHaveBeenCalledOnce()
    expect(radioMetadata.stopRadioMetadataWatch).toHaveBeenCalledOnce()
  })

  it('keeps the station selected, so the player still shows it paused', async () => {
    const playback = usePlaybackStore()
    await playback.playRadioStation(station)

    await playback.togglePlay()

    expect(playback.radioStation?.streamUrl).toBe(station.streamUrl)
    expect(playback.isPlaying).toBe(false)
  })

  it('reconnects live on play rather than resuming a stale buffer', async () => {
    const playback = usePlaybackStore()
    await playback.playRadioStation(station)
    await playback.togglePlay()
    engine.playLive.mockClear()

    await playback.togglePlay()

    expect(engine.playLive).toHaveBeenCalledWith(
      expect.stringContaining(encodeURIComponent(station.streamUrl)),
      { holdsConnection: true },
    )
    expect(engine.resume).not.toHaveBeenCalled()
    expect(playback.isPlaying).toBe(true)
  })

  it('restarts the title-only watch on play, in direct mode', async () => {
    useRadioSettingsStore().castDirectly = true
    const playback = usePlaybackStore()
    await playback.playRadioStation(station)
    await playback.togglePlay()
    vi.mocked(radioMetadata.startRadioMetadataWatch).mockClear()

    await playback.togglePlay()

    expect(engine.playLive).toHaveBeenCalledWith(station.streamUrl)
    expect(radioMetadata.startRadioMetadataWatch).toHaveBeenCalledWith(station.streamUrl)
  })

  it('drops a title held for the connection just ended, and any buffering flag', async () => {
    const playback = usePlaybackStore()
    const radioMeta = useRadioMetadataStore()
    await playback.playRadioStation(station)
    const cancel = vi.spyOn(radioMeta, 'cancelPendingTitle')

    await playback.togglePlay()

    expect(cancel).toHaveBeenCalled()
    expect(playback.radioBuffering).toBe(false)
  })

  it('leaves a paused song exactly as it was', async () => {
    // The live-radio rule must not reach a track: a paused track keeps its
    // buffer and its position, which is the whole point of pausing one.
    const playback = usePlaybackStore()
    playback.setQueue([makeSong('a')], 0)
    playback.isPlaying = true

    await playback.togglePlay()

    expect(engine.pause).toHaveBeenCalledOnce()
    expect(engine.stop).not.toHaveBeenCalled()
    expect(radioMetadata.stopRadioMetadataWatch).not.toHaveBeenCalled()
  })
})

describe('pausing a station in a group', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    engine = fakeEngine()
    vi.mocked(getAudioEngine).mockReturnValue(
      engine as unknown as ReturnType<typeof getAudioEngine>,
    )
  })

  it('keeps group mode and the station it is on', async () => {
    const playback = usePlaybackStore()
    await playback.playRadioStation(station, {
      id: 'g1',
      name: 'Mood',
      stationIds: ['r1'],
      lastStationId: null,
    })

    await playback.togglePlay()

    expect(playback.radioGroup?.id).toBe('g1')
    expect(playback.radioStation?.id).toBe('r1')
    expect(playback.radioGroupActive).toBe(true)
  })
})

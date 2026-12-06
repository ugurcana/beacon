import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { NativeAudioEngine } from '@/services/nativeAudioEngine'
import { dispatchAndroidRemote, setAndroidRemoteHandler } from '@/services/androidRemote'

type Bridge = NonNullable<Window['BeaconAndroid']>

let bridge: { [K in keyof Bridge]: ReturnType<typeof vi.fn> }

beforeEach(() => {
  bridge = {
    load: vi.fn(),
    play: vi.fn(),
    pause: vi.fn(),
    stop: vi.fn(),
    seek: vi.fn(),
    setVolume: vi.fn(),
    setReplayGain: vi.fn(),
    setMetadata: vi.fn(),
    setAvailableCommands: vi.fn(),
    getState: vi.fn(() => '{}'),
  }
  window.BeaconAndroid = bridge as unknown as Bridge
})

afterEach(() => {
  delete window.BeaconAndroid
  delete window.__beaconAndroidEvent
  setAndroidRemoteHandler(null)
  vi.restoreAllMocks()
})

function event(name: string, payload: Record<string, unknown> = {}): void {
  window.__beaconAndroidEvent!(JSON.stringify({ type: name, ...payload }))
}

describe('NativeAudioEngine', () => {
  it('resolves a relative stream URL against the page before loading it', () => {
    const engine = new NativeAudioEngine()

    engine.load('/rest/stream.view?id=1', 12, 0.5, { hls: true })

    expect(bridge.load).toHaveBeenCalledWith(
      new URL('/rest/stream.view?id=1', window.location.href).toString(),
      12,
      false,
      true,
    )
    expect(bridge.setReplayGain).toHaveBeenCalledWith(0.5)
  })

  it('play() loads and then starts, matching the web engine', () => {
    const engine = new NativeAudioEngine()

    engine.play('http://server.example/stream', 3)

    expect(bridge.load).toHaveBeenCalledWith('http://server.example/stream', 3, false, false)
    expect(bridge.play).toHaveBeenCalled()
  })

  it('playLive() tells the native player it is live', () => {
    const engine = new NativeAudioEngine()

    engine.playLive('/api/stream/radio?url=x', { holdsConnection: true })

    expect(bridge.load).toHaveBeenCalledWith(
      new URL('/api/stream/radio?url=x', window.location.href).toString(),
      0,
      true,
      false,
    )
    expect(bridge.play).toHaveBeenCalled()
  })

  it('maps native events onto the engine callbacks the store listens to', () => {
    const engine = new NativeAudioEngine()
    const time = vi.fn()
    const duration = vi.fn()
    const buffered = vi.fn()
    const playing = vi.fn()
    const ended = vi.fn()
    const error = vi.fn()
    const reconnect = vi.fn()
    const externalPause = vi.fn()
    Object.assign(engine, {
      onTimeUpdate: time,
      onDurationChange: duration,
      onBufferedChange: buffered,
      onPlaying: playing,
      onEnded: ended,
      onError: error,
      onReconnectStateChange: reconnect,
      onExternalPause: externalPause,
    })

    event('timeupdate', { position: 4 })
    event('durationchange', { duration: 200 })
    event('buffered', { end: 30 })
    event('playing')
    event('paused', { external: true })
    event('ended')
    event('error', { message: 'offline' })
    event('reconnecting', { reconnecting: true })

    expect(time).toHaveBeenLastCalledWith(4)
    expect(duration).toHaveBeenLastCalledWith(200)
    expect(buffered).toHaveBeenLastCalledWith(30)
    expect(playing).toHaveBeenCalled()
    expect(externalPause).toHaveBeenCalled()
    expect(ended).toHaveBeenCalled()
    expect(error).toHaveBeenLastCalledWith('offline')
    expect(reconnect).toHaveBeenLastCalledWith(true)
  })

  it('does not report a pause the page itself asked for as external', () => {
    const engine = new NativeAudioEngine()
    const externalPause = vi.fn()
    engine.onExternalPause = externalPause

    event('paused', { external: false })

    expect(externalPause).not.toHaveBeenCalled()
    expect(engine.isPaused).toBe(true)
  })

  it('turns a native remote command into the shared event', () => {
    const received = vi.fn()
    setAndroidRemoteHandler(received)
    new NativeAudioEngine()

    event('remote', { action: 'seek', position: 61.5 })

    expect(received).toHaveBeenCalledWith({ action: 'seek', position: 61.5 })
  })

  it('passes the notification heart on, and nothing it does not know', () => {
    const received = vi.fn()
    setAndroidRemoteHandler(received)
    new NativeAudioEngine()

    event('remote', { action: 'favorite' })
    event('remote', { action: 'delete-everything' })

    expect(received).toHaveBeenCalledTimes(1)
    expect(received).toHaveBeenCalledWith({ action: 'favorite' })
  })

  it('forwards pause and stop differently', () => {
    const engine = new NativeAudioEngine()

    engine.pause()
    engine.stop()

    expect(bridge.pause).toHaveBeenCalledTimes(1)
    expect(bridge.stop).toHaveBeenCalledTimes(1)
  })

  it('has no analyser and an equalizer that is a no-op', () => {
    const engine = new NativeAudioEngine()

    expect(engine.hasAnalyser).toBe(false)
    expect(() => engine.getAnalyser()).toThrow()
    expect(() => engine.setEqualizer([{ frequency: 62, gain: 6, q: 1 }])).not.toThrow()
  })

  it('reports the buffered amount relative to the reported position', () => {
    const engine = new NativeAudioEngine()

    event('timeupdate', { position: 10 })
    event('buffered', { end: 25 })

    expect(engine.bufferedAhead).toBe(15)
  })

  it('ignores malformed event payloads', () => {
    const engine = new NativeAudioEngine()
    const time = vi.fn()
    engine.onTimeUpdate = time

    window.__beaconAndroidEvent!('not json')
    window.__beaconAndroidEvent!('{"type":"timeupdate","position":"later"}')

    expect(time).toHaveBeenCalledWith(0)
  })

  it('lets the remote event reach the handler registered by the media session', () => {
    const handler = vi.fn()
    setAndroidRemoteHandler(handler)

    dispatchAndroidRemote({ action: 'next' })

    expect(handler).toHaveBeenCalledWith({ action: 'next' })
  })
})

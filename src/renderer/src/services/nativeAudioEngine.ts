/** The Android app's player, driven through its JavaScript bridge.
 *
 * Same public surface as AudioEngine (services/playbackEngine.ts), so the
 * playback store and everything below it keep working unchanged. The
 * native side owns the actual ExoPlayer; this class translates the engine's
 * calls into bridge calls and the bridge's events back into the callbacks
 * the store already listens to. */

import { dispatchAndroidRemote, type AndroidRemoteAction } from './androidRemote'
import type { PlaybackEngine } from './playbackEngine'
import type { EqualizerBand } from './equalizer'
import { settleNativeGet } from './nativeHttp'

interface AndroidEvent {
  type?: unknown
  position?: unknown
  duration?: unknown
  end?: unknown
  external?: unknown
  message?: unknown
  reconnecting?: unknown
  action?: unknown
  id?: unknown
  status?: unknown
  body?: unknown
}

/** Relative stream and artwork URLs are the web build's normal shape; the
 * native player needs an absolute one. Resolving against the page's own
 * address keeps it on the same origin the bridge was injected for. */
function absolute(url: string): string {
  try {
    return new URL(url, window.location.href).toString()
  } catch {
    return url
  }
}

function number(value: unknown, fallback = 0): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : fallback
}

export class NativeAudioEngine implements PlaybackEngine {
  private readonly bridge = window.BeaconAndroid!

  private paused = true
  private endedState = false
  private sourceFailed = false
  private positionSeconds = 0
  private bufferedEndSeconds = 0
  /** A transcode that begins at a chosen second: the native clock starts at
   * 0 while the reported position does not. */
  private offsetSeconds = 0
  private expectedDuration: number | null = null

  onTimeUpdate: ((position: number) => void) | null = null
  onEnded: (() => void) | null = null
  onError: ((message: string) => void) | null = null
  onDurationChange: ((duration: number) => void) | null = null
  onBufferedChange: ((end: number) => void) | null = null
  onReconnectStateChange: ((reconnecting: boolean) => void) | null = null
  onConnectionLost: (() => void) | null = null
  /** Never fires on Android yet: the app's error event does not say whether
   * the file is broken or the connection dropped, and only the first should
   * skip a song. Until it does, an error stops playback as before. */
  onUnplayable: (() => void) | null = null
  /** Never fires on Android: the native player does its own reconnecting,
   * and the silence report belongs to connect's relay on the web engine. */
  onSilence: ((seconds: number) => void) | null = null
  onPlaying: (() => void) | null = null
  onExternalPause: (() => void) | null = null

  constructor() {
    window.__beaconAndroidEvent = (payload: string) => this.handleEvent(payload)
  }

  load(
    url: string,
    startPosition = 0,
    gain = 1,
    { hls = false }: { hls?: boolean; mix?: boolean } = {},
  ): void {
    this.reset()
    this.bridge.load(absolute(url), startPosition, false, hls)
    this.bridge.setReplayGain(gain)
  }

  play(
    url: string,
    startPosition = 0,
    gain = 1,
    options: { hls?: boolean; mix?: boolean } = {},
  ): void {
    this.load(url, startPosition, gain, options)
    this.resume()
  }

  playLive(url: string, _options: { holdsConnection?: boolean } = {}): void {
    this.reset()
    this.bridge.load(absolute(url), 0, true, /\.m3u8(\?|$)/i.test(url))
    this.bridge.setReplayGain(1)
    this.resume()
  }

  playFrom(
    urlFor: (seconds: number) => string,
    seconds: number,
    gain = 1,
    duration: number | null = null,
  ): void {
    this.loadFrom(urlFor, seconds, gain, duration)
    this.resume()
  }

  loadFrom(
    urlFor: (seconds: number) => string,
    seconds: number,
    gain = 1,
    duration: number | null = null,
  ): void {
    this.load(urlFor(seconds), 0, gain)
    this.offsetSeconds = Math.max(0, seconds)
    this.expectedDuration = duration
  }

  setExpectedDuration(seconds: number | null): void {
    this.expectedDuration = seconds
  }

  setReplayGain(multiplier: number): void {
    this.bridge.setReplayGain(multiplier)
  }

  pause(): void {
    this.bridge.pause()
  }

  resume(): void {
    this.bridge.play()
  }

  stop(): void {
    this.bridge.stop()
    this.reset()
  }

  seek(position: number): void {
    this.positionSeconds = position
    this.bridge.seek(Math.max(0, position - this.offsetSeconds))
  }

  setVolume(volume: number): void {
    this.bridge.setVolume(Math.min(1, Math.max(0, volume)))
  }

  setEqualizer(_bands: readonly EqualizerBand[]): void {
    // No Android equalizer in phase 1. The UI hides itself through the same
    // hasAnalyser check that hides it on a phone browser without Web Audio.
  }

  get isPaused(): boolean {
    return this.paused
  }

  get hasEnded(): boolean {
    return this.endedState
  }

  get failed(): boolean {
    return this.sourceFailed
  }

  get canSetVolume(): boolean {
    return true
  }

  get bufferedAhead(): number {
    return Math.max(0, this.bufferedEndSeconds - this.positionSeconds)
  }

  get hasAnalyser(): boolean {
    return false
  }

  getAnalyser(): AnalyserNode {
    throw new Error('Web Audio analyser unavailable on Android')
  }

  private reset(): void {
    this.paused = true
    this.endedState = false
    this.sourceFailed = false
    this.positionSeconds = 0
    this.bufferedEndSeconds = 0
    this.offsetSeconds = 0
    this.expectedDuration = null
    this.onBufferedChange?.(0)
  }

  private handleEvent(payload: string): void {
    let event: AndroidEvent
    try {
      event = JSON.parse(payload) as AndroidEvent
    } catch {
      return
    }
    if (!event || typeof event !== 'object') return

    switch (event.type) {
      case 'timeupdate':
        this.positionSeconds = number(event.position) + this.offsetSeconds
        this.onTimeUpdate?.(this.positionSeconds)
        break
      case 'durationchange': {
        const duration = number(event.duration, this.expectedDuration ?? 0) + this.offsetSeconds
        if (duration > 0) this.onDurationChange?.(duration)
        break
      }
      case 'buffered':
        this.bufferedEndSeconds = number(event.end) + this.offsetSeconds
        this.onBufferedChange?.(this.bufferedEndSeconds)
        break
      case 'playing':
        this.paused = false
        this.endedState = false
        this.sourceFailed = false
        this.onReconnectStateChange?.(false)
        this.onPlaying?.()
        break
      case 'paused':
        this.paused = true
        if (event.external === true) this.onExternalPause?.()
        break
      case 'ended':
        this.paused = true
        this.endedState = true
        this.onEnded?.()
        break
      case 'error':
        this.paused = true
        this.sourceFailed = true
        this.onError?.(typeof event.message === 'string' ? event.message : 'Playback error')
        break
      case 'reconnecting':
        this.onReconnectStateChange?.(event.reconnecting === true)
        break
      case 'remote':
        this.handleRemote(event)
        break
      case 'httpResult':
        settleNativeGet(event.id, event.status, event.body)
        break
    }
  }

  private handleRemote(event: AndroidEvent): void {
    const action = event.action
    if (!isRemoteAction(action)) return
    dispatchAndroidRemote({
      action,
      ...(action === 'seek' ? { position: number(event.position) } : {}),
    })
  }
}

function isRemoteAction(action: unknown): action is AndroidRemoteAction {
  return (
    action === 'play' ||
    action === 'pause' ||
    action === 'toggle' ||
    action === 'next' ||
    action === 'previous' ||
    action === 'seek' ||
    action === 'favorite'
  )
}

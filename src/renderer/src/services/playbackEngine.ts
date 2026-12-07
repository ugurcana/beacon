/** The surface the playback store drives this device's audio through.
 *
 * Two implementations: AudioEngine for a browser's own <audio> element (and
 * Electron), NativeAudioEngine for the Android app's Media3 player. Keeping
 * the shape in one place is what lets every existing caller keep working
 * unchanged - see services/audioEngine.ts and services/nativeAudioEngine.ts.
 */

import type { EqualizerBand } from './equalizer'

export interface PlaybackEngine {
  onTimeUpdate: ((position: number) => void) | null
  onEnded: (() => void) | null
  onError: ((message: string) => void) | null
  onDurationChange: ((duration: number) => void) | null
  onBufferedChange: ((end: number) => void) | null
  onReconnectStateChange: ((reconnecting: boolean) => void) | null
  onConnectionLost: (() => void) | null
  /** What should be playing cannot be: broken, missing or in an unknown
   * format. The playback store skips to the next song on it. */
  onUnplayable: (() => void) | null
  onSilence: ((seconds: number) => void) | null
  onPlaying: (() => void) | null
  onExternalPause: (() => void) | null

  load(
    url: string,
    startPosition?: number,
    gain?: number,
    options?: { hls?: boolean; mix?: boolean },
  ): void
  play(
    url: string,
    startPosition?: number,
    gain?: number,
    options?: { hls?: boolean; mix?: boolean },
  ): void
  playFrom(
    urlFor: (seconds: number) => string,
    seconds: number,
    gain?: number,
    duration?: number | null,
  ): void
  loadFrom(
    urlFor: (seconds: number) => string,
    seconds: number,
    gain?: number,
    duration?: number | null,
  ): void
  playLive(url: string, options?: { holdsConnection?: boolean }): void
  setExpectedDuration(seconds: number | null): void
  setReplayGain(multiplier: number): void
  pause(): void
  resume(): void
  stop(): void
  seek(position: number): void
  setVolume(volume: number): void
  setEqualizer(bands: readonly EqualizerBand[]): void

  readonly isPaused: boolean
  readonly hasEnded: boolean
  readonly failed: boolean
  readonly canSetVolume: boolean
  readonly bufferedAhead: number
  readonly hasAnalyser: boolean
  getAnalyser(): AnalyserNode
}

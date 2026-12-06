import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const bridge = {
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

beforeEach(() => {
  vi.resetModules()
  delete window.BeaconAndroid
})

afterEach(() => {
  delete window.BeaconAndroid
  delete window.__beaconAndroidEvent
  vi.restoreAllMocks()
})

describe('getAudioEngine()', () => {
  it('uses the browser engine outside the Android app', async () => {
    const { AudioEngine, getAudioEngine } = await import('@/services/audioEngine')

    expect(getAudioEngine()).toBeInstanceOf(AudioEngine)
  })

  it('uses the native engine when the Android bridge is present', async () => {
    window.BeaconAndroid = bridge as unknown as Window['BeaconAndroid']
    const { getAudioEngine } = await import('@/services/audioEngine')
    const { NativeAudioEngine } = await import('@/services/nativeAudioEngine')

    expect(getAudioEngine()).toBeInstanceOf(NativeAudioEngine)
  })

  it('returns the same instance every time', async () => {
    const { getAudioEngine } = await import('@/services/audioEngine')

    expect(getAudioEngine()).toBe(getAudioEngine())
  })
})

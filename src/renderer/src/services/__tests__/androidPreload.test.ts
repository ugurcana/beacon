import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { usePlaybackStore } from '@/stores/playback'
import { makeSong } from '@/stores/__tests__/fixtures'
import { installAndroidPreload, songsToPreload } from '../androidPreload'

const ids = () => songsToPreload().map((song) => song.id)

function playing(count: number, index: number) {
  const store = usePlaybackStore()
  // mp3 at a low bitrate: fits any quality setting, so it is not converted.
  store.queue = Array.from({ length: count }, (_, i) =>
    makeSong(String(i), { format: 'mp3', bitRate: 128 }),
  )
  store.currentIndex = index
  return store
}

beforeEach(() => setActivePinia(createPinia()))
afterEach(() => delete window.BeaconAndroid)

describe('songsToPreload', () => {
  it('names the songs after the current one, in order', () => {
    playing(10, 4)
    expect(ids()).toEqual(['5', '6', '7'])
  })

  it('ends with the queue, or goes round with repeat-all', () => {
    const store = playing(5, 3)
    expect(ids()).toEqual(['4'])
    store.repeatMode = 'all'
    expect(ids()).toEqual(['4', '0', '1'])
  })

  it('never names the current song, however short the repeating queue', () => {
    const store = playing(2, 0)
    store.repeatMode = 'all'
    expect(ids()).toEqual(['1'])
  })

  it('has nothing to fetch for a station or under repeat-one', () => {
    const store = playing(5, 0)
    store.repeatMode = 'one'
    expect(ids()).toEqual([])
    store.repeatMode = 'off'
    store.radioStation = { id: 'r', name: 'Radio', streamUrl: 'http://radio.example/live' } as never
    expect(ids()).toEqual([])
  })
})

describe('installAndroidPreload', () => {
  function sentTo(preload: ReturnType<typeof vi.fn>): (string | null)[] {
    const urls = JSON.parse(preload.mock.lastCall![0] as string) as string[]
    return urls.map((url) => new URL(url).searchParams.get('id'))
  }

  it('hands the app the list again whenever it changes, and only then', async () => {
    const preload = vi.fn()
    window.BeaconAndroid = { preload } as never
    installAndroidPreload()
    const store = playing(6, 0)
    await nextTick()
    expect(sentTo(preload)).toEqual(['1', '2', '3'])

    store.localPosition = 12
    await nextTick()
    expect(preload).toHaveBeenCalledTimes(1)

    store.currentIndex = 1
    await nextTick()
    expect(sentTo(preload)).toEqual(['2', '3', '4'])
  })

  it('leaves an app without the method alone', async () => {
    window.BeaconAndroid = {} as never
    expect(() => installAndroidPreload()).not.toThrow()
  })

  it('asks for a transcode by the URL it will be played from', async () => {
    const preload = vi.fn()
    window.BeaconAndroid = { preload } as never
    installAndroidPreload()
    const store = playing(2, 0)
    store.localQuality = { format: 'mp3', bitrate: 96 }
    await nextTick()
    const [url] = JSON.parse(preload.mock.lastCall![0] as string) as string[]
    expect(url).toMatch(/\/stream\/local\/1\?.*fmt=mp3&br=96&start=0\.000$/)
  })
})

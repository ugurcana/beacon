import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { fetchConnect } from '../http'
import { useAuthStore } from '@/stores/auth'
import { settleNativeGet } from '@/services/nativeHttp'
import {
  fetchRadioMetadata,
  fetchRadioTitleHistory,
  RADIO_TITLE_PAGE_SIZE,
  radioCoverSource,
  searchRadioTitleHistory,
  startRadioMetadataWatch,
  stopRadioMetadataWatch,
} from '../radioMetadata'

vi.mock('../http', () => ({ fetchConnect: vi.fn() }))

describe('radioMetadata', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  describe('startRadioMetadataWatch', () => {
    it('posts the stream url to /radio-metadata/start', () => {
      vi.mocked(fetchConnect).mockResolvedValue({ status: 'ok' })

      startRadioMetadataWatch('https://station.example/stream')

      expect(fetchConnect).toHaveBeenCalledWith('/radio-metadata/start', {
        method: 'POST',
        body: { url: 'https://station.example/stream' },
      })
    })

    it('never throws when the request itself fails', () => {
      vi.mocked(fetchConnect).mockRejectedValue(new Error('unreachable'))

      expect(() => startRadioMetadataWatch('https://station.example/stream')).not.toThrow()
    })
  })

  describe('stopRadioMetadataWatch', () => {
    it('posts to /radio-metadata/stop', () => {
      vi.mocked(fetchConnect).mockResolvedValue({ status: 'ok' })

      stopRadioMetadataWatch()

      expect(fetchConnect).toHaveBeenCalledWith('/radio-metadata/stop', { method: 'POST' })
    })

    it('never throws when the request itself fails', () => {
      vi.mocked(fetchConnect).mockRejectedValue(new Error('unreachable'))

      expect(() => stopRadioMetadataWatch()).not.toThrow()
    })
  })

  // The Android app with the screen off: the hidden page's own responses
  // are held back there, so the app makes the request and answers through
  // the bridge (services/nativeHttp.ts).
  describe('fetchRadioMetadata in the Android app', () => {
    let hidden: { mockRestore(): void }
    const httpGet = vi.fn()

    beforeEach(() => {
      setActivePinia(createPinia())
      Object.assign(useAuthStore(), { apiUrl: '/api', connectToken: 'tok', sessionId: 'sess' })
      window.BeaconAndroid = { httpGet } as unknown as Window['BeaconAndroid']
      hidden = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden')
    })

    afterEach(() => {
      delete window.BeaconAndroid
      hidden.mockRestore()
    })

    it('asks the app while hidden, with the same credentials', async () => {
      const result = fetchRadioMetadata(5)
      expect(fetchConnect).not.toHaveBeenCalled()
      const [id, url, headers] = httpGet.mock.calls[0]!
      expect(url).toBe(`${window.location.origin}/api/radio-metadata?since=5`)
      expect(JSON.parse(headers)).toEqual({ 'X-Connect-Token': 'tok', 'X-Connect-Session': 'sess' })

      settleNativeGet(id, 200, JSON.stringify({ url: 'u', title: 'A - B', history: [] }))
      await expect(result).resolves.toMatchObject({ title: 'A - B' })
    })

    it('fails like a fetch would when the app got no answer', async () => {
      const result = fetchRadioMetadata()
      settleNativeGet(httpGet.mock.calls[0]![0], 0, '')
      await expect(result).rejects.toThrow()
    })

    it('uses its own fetch while the page is on screen', async () => {
      hidden.mockRestore()
      vi.mocked(fetchConnect).mockResolvedValue({ url: null, title: null, history: [] })
      await fetchRadioMetadata()
      expect(fetchConnect).toHaveBeenCalled()
      expect(httpGet).not.toHaveBeenCalled()
    })
  })

  describe('fetchRadioMetadata', () => {
    it('resolves to the title, log and stream info the backend reports', async () => {
      const history = [{ title: 'Artist - Track', at: 1_757_000_000 }]
      vi.mocked(fetchConnect).mockResolvedValue({
        url: 'http://station',
        title: 'Artist - Track',
        history,
        bitrate: 320,
        codec: 'MP3',
        relayBitrate: null,
        relayReason: null,
        relayContentType: null,
      })

      await expect(fetchRadioMetadata()).resolves.toEqual({
        url: 'http://station',
        title: 'Artist - Track',
        coverUrl: null,
        history,
        bitrate: 320,
        codec: 'MP3',
        relayBitrate: null,
        relayReason: null,
        relayContentType: null,
      })
      expect(fetchConnect).toHaveBeenCalledWith('/radio-metadata')
    })

    it('resolves to an empty log when nothing has been seen yet', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({
        url: null,
        title: null,
        history: [],
        bitrate: null,
        codec: null,
        relayBitrate: null,
        relayReason: null,
        relayContentType: null,
      })

      await expect(fetchRadioMetadata()).resolves.toEqual({
        url: null,
        title: null,
        coverUrl: null,
        history: [],
        bitrate: null,
        codec: null,
        relayBitrate: null,
        relayReason: null,
        relayContentType: null,
      })
    })

    it('carries what the relay is doing to the station right now', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({
        title: null,
        history: [],
        relay_bitrate: 96,
        relay_reason: 'quality_limit',
      })

      const metadata = await fetchRadioMetadata()

      expect(metadata.relayBitrate).toBe(96)
      expect(metadata.relayReason).toBe('quality_limit')
    })

    it('reads a station that is passed through as exactly that', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({ title: null, history: [] })

      const metadata = await fetchRadioMetadata()

      expect(metadata.relayBitrate).toBeNull()
      expect(metadata.relayReason).toBeNull()
    })

    it('asks only for what is newer than the entry it already holds', async () => {
      // The whole point of the delta: a poll every 8s used to carry the
      // entire log back each time.
      vi.mocked(fetchConnect).mockResolvedValue({ title: null, history: [] })

      await fetchRadioMetadata(1_757_000_000.5)

      expect(fetchConnect).toHaveBeenCalledWith('/radio-metadata?since=1757000000.5')
    })

    it('survives a backend too old to send a log or stream info at all', async () => {
      // The desktop app bundles its own connect, but a browser client can
      // be talking to a Beacon server that hasn't been updated yet — an
      // absent field must read as "no history"/"nothing declared", not as
      // undefined reaching the components that render them.
      vi.mocked(fetchConnect).mockResolvedValue({ title: 'Artist - Track' })

      await expect(fetchRadioMetadata()).resolves.toEqual({
        // Which is exactly why a *missing* station is not treated as a
        // mismatch by the poll that reads this — see RadioMetadata.url.
        url: null,
        title: 'Artist - Track',
        coverUrl: null,
        history: [],
        bitrate: null,
        codec: null,
        relayBitrate: null,
        relayReason: null,
        relayContentType: null,
      })
    })
  })

  describe('the station cover (ICY StreamUrl)', () => {
    it('maps the backend cover_url to coverUrl', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({
        title: 'Artist - Track',
        history: [],
        cover_url: '/radio-metadata/cover?v=abc123',
      })

      await expect(fetchRadioMetadata()).resolves.toMatchObject({
        coverUrl: '/radio-metadata/cover?v=abc123',
      })
    })

    it('carries both the token and the session in the query for an <img>', () => {
      expect(radioCoverSource('/radio-metadata/cover?v=abc', '/api', 'a token', 'sess 1')).toBe(
        '/api/radio-metadata/cover?v=abc&token=a%20token&session=sess%201',
      )
    })

    it('passes a missing cover through as null', () => {
      expect(radioCoverSource(null, '/api', 'tok', 'sess')).toBeNull()
    })
  })

  describe('fetchRadioTitleHistory', () => {
    it('asks for one page older than the oldest entry held', async () => {
      const page = [{ title: 'Artist - Older', at: 1_756_000_000 }]
      vi.mocked(fetchConnect).mockResolvedValue({ url: 'http://station', history: page })

      await expect(fetchRadioTitleHistory(1_757_000_000.5)).resolves.toEqual({
        url: 'http://station',
        history: page,
      })

      expect(fetchConnect).toHaveBeenCalledWith(
        `/radio-metadata/history?before=1757000000.5&limit=${RADIO_TITLE_PAGE_SIZE}`,
      )
    })

    it('reads an answer with no history at all as the end of the log', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({})

      await expect(fetchRadioTitleHistory(1_757_000_000)).resolves.toEqual({
        url: null,
        history: [],
      })
    })
  })

  describe('searchRadioTitleHistory', () => {
    it('asks the whole log for the query, without the exact flag by default', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({ url: 'http://station', history: [] })

      await searchRadioTitleHistory('kate bush')

      expect(fetchConnect).toHaveBeenCalledWith(
        `/radio-metadata/history?q=kate%20bush&limit=${RADIO_TITLE_PAGE_SIZE}`,
      )
    })

    it('adds the exact flag when exact matching is on', async () => {
      vi.mocked(fetchConnect).mockResolvedValue({ url: 'http://station', history: [] })

      await searchRadioTitleHistory('players', true)

      expect(fetchConnect).toHaveBeenCalledWith(
        `/radio-metadata/history?q=players&limit=${RADIO_TITLE_PAGE_SIZE}&exact=true`,
      )
    })
  })
})

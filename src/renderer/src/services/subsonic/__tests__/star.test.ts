import { afterEach, describe, expect, it, vi } from 'vitest'
import { SubsonicClient } from '../client'
import { settleNativeGet } from '@/services/nativeHttp'

const client = new SubsonicClient('http://connect:8080', 'u=bob&t=abc&s=xyz', 'tok', 'sess')

function setVisibility(state: 'visible' | 'hidden') {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state })
}

describe('SubsonicClient favorites', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    delete window.BeaconAndroid
    setVisibility('visible')
  })

  it('stars through the page itself while it is on screen', async () => {
    const fetchMock = vi.fn(async () => ({
      ok: true,
      json: async () => ({ 'subsonic-response': { status: 'ok' } }),
    }))
    vi.stubGlobal('fetch', fetchMock)
    const httpGet = vi.fn()
    window.BeaconAndroid = { httpGet } as unknown as Window['BeaconAndroid']

    await client.star({ id: 's1' })

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(httpGet).not.toHaveBeenCalled()
  })

  /** The notification's heart with the screen off: the hidden page's own
   * answer would only come once the screen is back on. */
  it('goes through the Android app while the page is hidden', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
    const httpGet = vi.fn((id: number) =>
      queueMicrotask(() =>
        settleNativeGet(id, 200, JSON.stringify({ 'subsonic-response': { status: 'ok' } })),
      ),
    )
    window.BeaconAndroid = { httpGet } as unknown as Window['BeaconAndroid']
    setVisibility('hidden')

    await client.unstar({ id: 's1' })

    expect(fetchMock).not.toHaveBeenCalled()
    const [, url, headers] = httpGet.mock.calls[0] as unknown as [number, string, string]
    expect(url).toContain('/rest/unstar.view?')
    expect(url).toContain('id=s1')
    expect(JSON.parse(headers)).toMatchObject({ 'X-Connect-Token': 'tok' })
  })

  it('fails when the app gets no answer', async () => {
    const httpGet = vi.fn((id: number) => queueMicrotask(() => settleNativeGet(id, 0, '')))
    window.BeaconAndroid = { httpGet } as unknown as Window['BeaconAndroid']
    setVisibility('hidden')

    await expect(client.star({ id: 's1' })).rejects.toThrow()
  })
})

import { fetchConnect } from './http'
import { useAuthStore } from '@/stores/auth'
import { nativeGet, nativeHttpAvailable } from '@/services/nativeHttp'

/** Starts (or, for a different URL, restarts) this session's ICY "now
 * playing" watch on the connect backend for `url` — see
 * core/icy_metadata.py's own docstring for why a plain HTML5 `<audio>`
 * element can never surface this itself. Called for every radio play,
 * local playback included (see stores/playback.ts's own call sites): local
 * playback never otherwise touches this backend at all, unlike casting,
 * which already does through /play-url.
 *
 * Fire-and-forget like registerRadioBrowserClick() — a station with no ICY
 * support, or a request that fails outright, just means no now-playing text
 * ever shows up, never a reason to interrupt or retry the actual playback
 * this is riding along with. */
export function startRadioMetadataWatch(url: string): void {
  void fetchConnect('/radio-metadata/start', { method: 'POST', body: { url } }).catch(() => {})
}

/** Stops this session's watch — called wherever radio playback itself
 * stops, so a stale title from the last station doesn't linger for the
 * next poll to pick up before its own watch has even connected. */
export function stopRadioMetadataWatch(): void {
  void fetchConnect('/radio-metadata/stop', { method: 'POST' }).catch(() => {})
}

/** One title this station has played, with the wall-clock time (epoch
 * seconds) it arrived — a time of day is what the reader is after, and it
 * may well be read on a different device than the one that was playing. */
export interface RadioTitleEntry {
  title: string
  at: number
}

/** How many entries a first load asks for, and how many each backwards
 * page holds. Mirrors connect's own _HISTORY_FIRST_PAGE/_HISTORY_MAX_PAGE,
 * and is what makes a shorter answer mean "that was the last of it" — see
 * fetchRadioTitleHistory(). */
export const RADIO_TITLE_PAGE_SIZE = 200

export interface RadioMetadata {
  /** Which station everything else in here describes — the backend's own
   * current station, which is not necessarily the one this device just
   * started: a relayed station only becomes current there once the player
   * has opened the new stream and the relay has connected to it, so a poll
   * in between is answered for the station before it. The caller compares
   * this against the station it is showing and drops what belongs to
   * another one (see stores/playback.ts's poll).
   *
   * null both while no station is current on the backend and when talking
   * to a connect too old to send it — which is why a mismatch, rather than
   * a missing match, is what a caller acts on. */
  url: string | null
  title: string | null
  /** A connect path for the current track's cover, from the station's
   * non-standard ICY StreamUrl (see connect/routes/radio.py); null when the
   * station sent none. Shown as the radio artwork in place of the station
   * logo — made absolute and token-authed by radioCoverSource(), since it
   * loads as an <img> and /radio-metadata/cover is behind the connect token. */
  coverUrl: string | null
  /** What this station has played, newest first. Built by the backend
   * rather than accumulated here from these very answers: the poll runs
   * every 8s and only while pollGate.ts allows it at all, so a locally
   * kept log would have holes exactly where nobody was watching, and a
   * different set of them on every device.
   *
   * With a `since` this is only what is newer than the entry named, which
   * on almost every poll is nothing at all; without one it is the newest
   * RADIO_TITLE_PAGE_SIZE. Either way it is a piece of the backend's log,
   * never the whole of it. */
  history: RadioTitleEntry[]
  /** What the station itself declares it broadcasts at, in kbps, and what
   * it is encoded as ("MP3", "AAC", ...) — read once per connection out of
   * the stream's own ICY response headers, so both are null for a station
   * that declares nothing usable. Deliberately the station's own numbers
   * rather than anything Beacon re-encodes to while casting, so they read
   * the same on every device. StreamInfoSection.vue is the consumer. */
  bitrate: number | null
  codec: string | null
  /** What Beacon's own relay is handing this device, and why it is not
   * simply passing the station through: `relayReason` is null whenever it
   * is (the common case), and otherwise one of connect's REASON_* keys —
   * the same ones a cast stream reports. Both are null for a station
   * played straight from its own URL, which no relay touches. */
  relayBitrate: number | null
  relayReason: string | null
  /** The content type the relay is handing out — "audio/mpeg" or
   * "audio/aac". Reported rather than assumed: a local player can inherit
   * the relay a cast started, so even a format nobody chose on this device
   * can be the one arriving. */
  relayContentType: string | null
}

/** The watch's current title, what the station has played and what it
 * broadcasts, polled — see stores/playback.ts's own poll loop. `title` is
 * null both while nothing has been seen yet (the watch just started, or
 * the station has no ICY support at all) and once genuinely stopped;
 * callers don't need to tell those apart.
 *
 * `since` is the `at` of the newest entry the caller already holds, and
 * asks for nothing but what is newer. Omitting it means "I have none of
 * it", answered with the newest RADIO_TITLE_PAGE_SIZE. */
export async function fetchRadioMetadata(since?: number): Promise<RadioMetadata> {
  const query = since === undefined ? '' : `?since=${encodeURIComponent(since)}`
  const response = await fetchRadioMetadataRaw(`/radio-metadata${query}`)
  const raw = response as RadioMetadata & {
    cover_url?: string | null
    relay_bitrate?: number | null
    relay_reason?: string | null
    relay_content_type?: string | null
  }
  return {
    url: response.url ?? null,
    title: response.title ?? null,
    coverUrl: raw.cover_url ?? null,
    history: response.history ?? [],
    bitrate: response.bitrate ?? null,
    codec: response.codec ?? null,
    relayBitrate: raw.relay_bitrate ?? null,
    relayReason: raw.relay_reason ?? null,
    relayContentType: raw.relay_content_type ?? null,
  }
}

/** In the Android app with the screen off, through the app itself: the
 * hidden page's own responses are held back there, and this title is what
 * the lock screen shows (see services/nativeHttp.ts). */
async function fetchRadioMetadataRaw(path: string): Promise<RadioMetadata> {
  if (document.visibilityState !== 'hidden' || !nativeHttpAvailable()) {
    return fetchConnect<RadioMetadata>(path)
  }
  const auth = useAuthStore()
  const headers: Record<string, string> = { 'X-Connect-Token': auth.connectToken }
  if (auth.sessionId) headers['X-Connect-Session'] = auth.sessionId
  const { status, body } = await nativeGet(`${auth.apiUrl}${path}`, headers)
  if (status < 200 || status >= 300) throw new Error(`radio-metadata: ${status || 'no answer'}`)
  return JSON.parse(body) as RadioMetadata
}

/** A RadioMetadata.coverUrl (a connect path, or null) turned into a URL an
 * <img> can load, or null. Built on `apiUrl` (connect's own location —
 * nginx's `/api` on the web build, not the Subsonic-proxy base), which is
 * what CoverArt recognises as its own proxy and fetches directly; a
 * connectUrl-based URL would be treated as a foreign image and re-proxied.
 *
 * Both the token and the session id ride in the query, not headers: this is
 * loaded by a plain <img> fetch (CoverArt's fetchDirect) that sends neither
 * X-Connect-Token nor X-Connect-Session. /radio-metadata/cover is behind
 * require_authenticated_session, which reads `session` from the query, so
 * without it the request lands on the default session — which has no cover —
 * and 401/404s. (fanart's image endpoint needs no session, which is why it
 * never hit this.) */
export function radioCoverSource(
  coverPath: string | null,
  apiUrl: string,
  connectToken: string,
  sessionId: string,
): string | null {
  if (!coverPath) return null
  const token = encodeURIComponent(connectToken)
  const session = encodeURIComponent(sessionId)
  return `${apiUrl}${coverPath}&token=${token}&session=${session}`
}

export interface RadioTitleHistoryPage {
  /** Same meaning as RadioMetadata.url, for the same reason. */
  url: string | null
  history: RadioTitleEntry[]
}

/** One page of entries older than `before` (the `at` of the oldest entry
 * the caller holds), newest first, and the station it is a page of — see
 * RadioMetadata.url for why a page has to name its own station.
 *
 * Fewer than RADIO_TITLE_PAGE_SIZE entries means the beginning of the log
 * has been reached. That is deliberately the only signal: a separate "has
 * more" flag is one more thing that can disagree with the list it
 * describes. */
export async function fetchRadioTitleHistory(before: number): Promise<RadioTitleHistoryPage> {
  const response = await fetchConnect<{ history: RadioTitleEntry[]; url?: string | null }>(
    `/radio-metadata/history?before=${encodeURIComponent(before)}&limit=${RADIO_TITLE_PAGE_SIZE}`,
  )
  return { url: response.url ?? null, history: response.history ?? [] }
}

/** The station's log searched for a typed query, newest match first — the
 * whole log the backend holds, not the pages this client happens to have
 * pulled. That is the point of it: what a reader can already see is what
 * scrolling would have found anyway.
 *
 * The backend matches words rather than a substring: case, accents and
 * punctuation are ignored, artist and track are searched together in any
 * order, and a half-typed or slightly misspelled word still matches (see
 * connect/core/title_match.py). So "kate bush hill" finds "Kate Bush -
 * Running Up That Hill", which a substring search would not. `exact` narrows
 * that to whole words, following the app-wide exact-search preference.
 *
 * No cursor, unlike the paging call above. The backend caps a station's log
 * at 1000 entries and answers a search from all of it in one go (see
 * routes/radio.py), so what comes back is the whole result unless a station
 * really has played one title more than RADIO_TITLE_PAGE_SIZE times. */
export async function searchRadioTitleHistory(
  query: string,
  exact = false,
): Promise<RadioTitleHistoryPage> {
  const exactParam = exact ? '&exact=true' : ''
  const response = await fetchConnect<{ history: RadioTitleEntry[]; url?: string | null }>(
    `/radio-metadata/history?q=${encodeURIComponent(query)}&limit=${RADIO_TITLE_PAGE_SIZE}${exactParam}`,
  )
  return { url: response.url ?? null, history: response.history ?? [] }
}

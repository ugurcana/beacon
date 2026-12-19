import { usePlaybackStore } from '@/stores/playback'
import { onStateChange } from '@/stores/playback/watchState'
import { useRadioMetadataStore } from '@/stores/radioMetadata'
import { useLibraryStore } from '@/stores/library'
import { isAndroidApp } from './platform'
import { setAndroidRemoteHandler } from './androidRemote'
import { radioFaviconUrl } from './connect/radio'
import { radioCoverSource } from './connect/radioMetadata'
import { useAuthStore } from '@/stores/auth'

// OS-level media keys (keyboard multimedia keys, Windows/macOS lock-screen
// controls, and the GNOME/KDE media widget on Linux over MPRIS) all read
// from this one browser-standard API rather than anything Electron- or
// platform-specific, so this one service covers every OS Beacon runs on.
// Guarded by `'mediaSession' in navigator` rather than assumed — desktop
// Chromium/Electron has it, but nothing else here should hard-fail if a
// future web/mobile-browser target doesn't.
//
// Confirmed live (2026-08-20, via `playerctl` on Hyprland/Linux) working
// for *local* playback — MPRIS registered correctly with real
// title/artist/album/length, and remote play/pause genuinely controlled
// it — on both a Chromium-based browser and Firefox/Gecko (Waterfox), so
// this isn't a Chromium-only thing the way an earlier version of this
// comment assumed. NOT exposed at all while casting, on either engine:
// the browser only reports a session to the OS while a real, audible
// <audio>/<video> element is actually playing in the tab, and casting
// sends no audio through one at all (it goes straight to the Sonos/
// Chromecast/AirPlay/DLNA device — see connect/routes/stream.py). A
// silent looping <audio> element could keep a "real" session alive during
// casting too, but that's fragile enough (autoplay policy quirks,
// volume-zero edge cases) to deliberately leave unimplemented — the cast
// target's own controls (its companion app, physical buttons) already
// cover that case. docs/help/faq/casting.md has the user-facing version of
// this same explanation.

// Re-derived on every playbackStore mutation (see initMediaSession()) —
// including ones with nothing to do with the current song (a position
// tick, a queue edit) — so these guard against rebuilding
// MediaMetadata/re-setting playbackState when nothing actually relevant
// changed, the same "cheap to over-call, just no-op internally" shape
// syncCastQueue()'s own $subscribe-driven callers already use elsewhere.
let lastMetadataKey: string | null = null
let lastPlaybackState: MediaSessionPlaybackState | null = null
let lastQueueHandlersSet: boolean | null = null
let lastPositionState: { key: string; position: number; at: number } | null = null

// The Android counterparts. Kept apart from the browser bookkeeping above:
// only one of the two paths ever runs in a given app.
let lastAndroidMetadataKey: string | null | undefined = undefined
let lastAndroidCommandsKey: string | null = null

// How far the store's position may be from where the OS has been
// extrapolating it since the last update before it is told again. Anything
// past it is a seek; below it is the ~4x/sec position tick, which the OS
// already advances by itself.
const POSITION_RESYNC_SECONDS = 2

/** Wrapped per-handler, not once around a whole block: Chromium accepts
 * every action this service registers, but a browser that only partially
 * implements this API (an older or non-Chromium one, were this ever to run
 * in one) shouldn't lose every handler just because one of them threw. */
function setHandler(action: MediaSessionAction, handler: MediaSessionActionHandler | null): void {
  try {
    navigator.mediaSession.setActionHandler(action, handler)
  } catch {
    // Not supported by this browser — that one control just doesn't
    // appear on the OS side; the rest still work.
  }
}

function updatePlaybackState(): void {
  const playback = usePlaybackStore()
  const state: MediaSessionPlaybackState = playback.isPlaying ? 'playing' : 'paused'
  if (state === lastPlaybackState) return
  lastPlaybackState = state
  navigator.mediaSession.playbackState = state
}

function updateMetadata(): void {
  const playback = usePlaybackStore()
  const song = playback.currentSong
  const radio = playback.radioStation
  // The station's own ICY "now playing" tag (services/connect/
  // radioMetadata.ts) - shown as the "artist" the same lock-screen/media-
  // widget surfaces this whole service targets would show for a song,
  // since a station has no artist field of its own to put there instead.
  const nowPlaying = radio ? useRadioMetadataStore().nowPlaying : null
  const group = playback.radioGroup
  const key = song
    ? `song:${song.id}`
    : radio
      ? `radio:${radio.name}:${nowPlaying ?? ''}:${group?.name ?? ''}`
      : null
  if (key === lastMetadataKey) return
  lastMetadataKey = key

  if (!song && !radio) {
    navigator.mediaSession.metadata = null
    return
  }

  const artwork: MediaImage[] = []
  if (song?.coverArtId) {
    // One size is enough — unlike <img>'s own srcset-style multi-size use
    // elsewhere, every OS surface this actually renders into (lock screen,
    // media widget) scales a single reasonably-sized image itself; there's
    // no real benefit to offering several like a website favicon set would.
    const url = useLibraryStore().client().coverArtUrl(song.coverArtId, 300)
    if (url) artwork.push({ src: url, sizes: '300x300' })
  }

  navigator.mediaSession.metadata = new MediaMetadata({
    title: song?.title ?? radio?.name ?? '',
    artist: song?.artist ?? nowPlaying ?? '',
    album: song?.album ?? group?.name ?? '',
    artwork,
  })
}

/** The track's length and position, told to the OS directly. Otherwise it
 * reads them off the <audio> element, and a transcode is served without a
 * length (connect/routes/local_stream.py) - on an iPhone the lock screen
 * then showed no total time for it, while the same track on Original did.
 * Cleared for a station, which has neither. */
function updatePositionState(): void {
  const session = navigator.mediaSession
  if (typeof session.setPositionState !== 'function') return
  const playback = usePlaybackStore()
  const song = playback.currentSong
  const duration = song ? playback.duration : 0
  if (!song || !(duration > 0)) {
    if (lastPositionState === null) return
    lastPositionState = null
    try {
      session.setPositionState()
    } catch {
      // Nothing to clear on a browser that rejects the call.
    }
    return
  }

  const key = `${song.id}:${duration}:${playback.isPlaying}`
  const now = performance.now()
  const position = Math.min(Math.max(0, playback.localPosition), duration)
  if (lastPositionState?.key === key) {
    const elapsed = playback.isPlaying ? (now - lastPositionState.at) / 1000 : 0
    const expected = lastPositionState.position + elapsed
    if (Math.abs(position - expected) < POSITION_RESYNC_SECONDS) return
  }
  lastPositionState = { key, position, at: now }
  try {
    // playbackRate stays 1 while paused: 0 is rejected, and the paused
    // state already reaches the OS through playbackState.
    session.setPositionState({ duration, position, playbackRate: 1 })
  } catch {
    // A browser that rejects it keeps reading the element, as before.
  }
}

/** Registers (or withdraws) the queue-shaped actions, following whether a
 * radio station is what's playing. A live stream has no previous/next track
 * and nothing to seek within — the playback store's own playPrevious()/
 * playNext()/seek() all return early for it — and an action handler is
 * exactly what makes the OS *draw* that button on a lock screen or media
 * widget, so leaving them registered puts skip arrows on a phone's lock
 * screen that do nothing at all. Withdrawing them (null) removes the
 * buttons instead, matching what CenterControls.vue/
 * MobileTransportControls.vue disable in the app's own UI.
 *
 * Kept behind lastQueueHandlersSet: this runs from the same $subscribe as
 * updateMetadata(), i.e. on every playback mutation including the ~4x/sec
 * position tick, and re-registering three handlers that many times a second
 * is work for nothing. */
function updateQueueHandlers(): void {
  // A group is the one kind of radio with somewhere for next/previous to go
  // — see the playback store's own hasNext/hasPrevious.
  const wanted = usePlaybackStore().radioGroupActive || usePlaybackStore().radioStation == null
  if (wanted === lastQueueHandlersSet) return
  lastQueueHandlersSet = wanted
  setQueueHandlers(wanted)
}

function setQueueHandlers(wanted: boolean): void {
  const playback = usePlaybackStore()
  setHandler('previoustrack', wanted ? () => void playback.playPrevious() : null)
  setHandler('nexttrack', wanted ? () => void playback.playNext() : null)
  setHandler(
    'seekto',
    wanted
      ? (details) => {
          if (details.seekTime != null) void playback.seek(details.seekTime)
        }
      : null,
  )
}

/** Called once from playbackStore.init() — sets up the action handlers
 * (play/pause/stop map straight onto the same actions PlayerBar.vue's own
 * buttons call; the queue-shaped ones come and go with
 * updateQueueHandlers() above) and a playbackStore subscription that keeps
 * metadata/playbackState/those handlers current from then on. Safe to call from
 * environments without the API (Docker/web on an older or non-Chromium
 * browser) — becomes a no-op rather than throwing. */
export function initMediaSession(): void {
  if (isAndroidApp()) {
    initAndroidMediaSession()
    return
  }
  if (!('mediaSession' in navigator)) return
  const playback = usePlaybackStore()

  setTransportHandlers()

  // detached: true — initMediaSession() is called from playbackStore.init(),
  // which itself runs inside App.vue's created(); an attached subscription
  // would be dropped with that component instance and never restored, so
  // the OS media widget would freeze on whatever it last showed.
  onStateChange(playback, () => {
    updateMetadata()
    updatePlaybackState()
    updateQueueHandlers()
    updatePositionState()
  }, [() => playback.currentSong])
  updateMetadata()
  updatePlaybackState()
  updateQueueHandlers()
  updatePositionState()
}

/** Registers every handler again, for the local element starting to play.
 *
 * WebKit tells the OS about an action only when setActionHandler() is
 * called while its command listener exists, and that listener comes and
 * goes with the page's media sessions, not with the page. Registered once
 * at startup, the handlers evidently arrived before it: the actions still
 * reached them, but the OS was never told which ones there are, so an
 * iPhone drew its default skip-10-seconds buttons instead of
 * previous/next (seen 2026-10-10; MediaSession::setActionHandler and
 * RemoteCommandListenerCocoa::updateSupportedCommands in WebKit's source).
 * Asserting them again whenever sound starts covers that, and a listener
 * replaced later on. */
export function reassertActionHandlers(): void {
  if (isAndroidApp()) return
  if (!('mediaSession' in navigator) || lastQueueHandlersSet === null) return
  setTransportHandlers()
  setQueueHandlers(lastQueueHandlersSet)
}

/** The Android app has no browser media session to register: the native
 * MediaSessionService owns the lock screen and notification. Metadata and
 * which buttons exist are pushed over the bridge instead, and the buttons
 * it sends back are routed through the same store actions the browser's
 * handlers above use. */
function initAndroidMediaSession(): void {
  const playback = usePlaybackStore()

  setAndroidRemoteHandler(({ action, position }) => {
    switch (action) {
      case 'play':
        if (!playback.isPlaying) void playback.togglePlay()
        break
      case 'pause':
        if (playback.isPlaying) void playback.togglePlay()
        break
      case 'toggle':
        void playback.togglePlay()
        break
      case 'next':
        void playback.playNext()
        break
      case 'previous':
        void playback.playPrevious()
        break
      case 'seek':
        if (position != null) void playback.seek(position)
        break
      case 'favorite':
        toggleCurrentFavorite()
        break
    }
  })

  onStateChange(
    playback,
    () => {
      updateAndroidMetadata()
      updateAndroidCommands()
    },
    // The heart in the notification is the song's own `starred`.
    [() => playback.currentSong],
  )
  // A station's title and cover live in their own store and change without
  // the playback store noticing.
  useRadioMetadataStore().$subscribe(() => updateAndroidMetadata(), { detached: true })
  updateAndroidMetadata()
  updateAndroidCommands()
}

/** The same metadata the browser path gives the OS, sent as JSON for the
 * native MediaSession. Artwork stays a server path here; the app resolves
 * it against the configured address and loads it itself. */
function updateAndroidMetadata(): void {
  const playback = usePlaybackStore()
  const song = playback.currentSong
  const radio = playback.radioStation
  const radioMeta = radio ? useRadioMetadataStore() : null
  const nowPlaying = radioMeta?.nowPlaying ?? null
  const group = playback.radioGroup
  const artworkUrl = song
    ? song.coverArtId
      ? useLibraryStore().client().coverArtUrl(song.coverArtId, 300)
      : null
    : radio
      ? androidRadioArtwork(radio, radioMeta?.coverUrl ?? null)
      : null
  const favorite = song && useAuthStore().capabilities.favorites ? song.starred : null
  const key = song
    ? `song:${song.id}:${artworkUrl ?? ''}:${favorite}`
    : radio
      ? `radio:${radio.name}:${nowPlaying ?? ''}:${group?.name ?? ''}:${artworkUrl ?? ''}`
      : null
  if (key === lastAndroidMetadataKey) return
  lastAndroidMetadataKey = key

  const bridge = window.BeaconAndroid
  if (!bridge) return
  if (!song && !radio) {
    bridge.setMetadata('{}')
    return
  }

  bridge.setMetadata(
    JSON.stringify({
      title: song?.title ?? radio?.name ?? '',
      artist: song?.artist ?? nowPlaying ?? '',
      album: song?.album ?? group?.name ?? '',
      artworkUrl: artworkUrl ?? '',
      duration: song?.duration ?? 0,
      isLive: !!radio,
      // The notification's heart; null leaves it out (a station, or a
      // server without favorites).
      favorite,
    }),
  )
}

/** The notification's heart. The song playing when it was pressed, even if
 * the answer comes back after the next one has started. */
function toggleCurrentFavorite(): void {
  const song = usePlaybackStore().currentSong
  if (!song || !useAuthStore().capabilities.favorites) return
  useLibraryStore()
    .toggleFavorite('song', song)
    .catch((error) => console.error('[mediaSession] Failed to change favorite:', error))
}

/** The current track's cover when the station sends one, else the
 * station's logo. Both go through connect, so the native side can fetch
 * them from the server's own origin, the only one it loads artwork from. */
function androidRadioArtwork(
  station: { homePageUrl?: string | null; favicon?: string | null },
  coverPath: string | null,
): string | null {
  const auth = useAuthStore()
  const cover = radioCoverSource(coverPath, auth.apiUrl, auth.connectToken, auth.sessionId)
  if (cover) return cover
  if (!station.homePageUrl && !station.favicon) return null
  return radioFaviconUrl(
    auth.apiUrl,
    auth.connectToken,
    station.homePageUrl ?? '',
    300,
    station.favicon ?? '',
  )
}

/** Which skip/seek buttons the notification should show. Same rule as
 * updateQueueHandlers() above: a station has nowhere to skip to, a radio
 * group does. */
function updateAndroidCommands(): void {
  const playback = usePlaybackStore()
  const wanted = {
    next: playback.hasNext,
    previous: playback.hasPrevious,
    seek: playback.radioGroupActive || playback.radioStation == null,
  }
  const key = JSON.stringify(wanted)
  if (key === lastAndroidCommandsKey) return
  lastAndroidCommandsKey = key
  window.BeaconAndroid?.setAvailableCommands(key)
}

function setTransportHandlers(): void {
  const playback = usePlaybackStore()
  // Checked against the current state before ever calling togglePlay() —
  // these are directional (the OS is asking "make it play"/"make it
  // pause"), not a toggle. Chromium is only supposed to invoke 'play' while
  // playbackState is 'paused' and 'pause' while it's 'playing', but a
  // duplicate/delayed action from the OS side (media-widget quirk, a
  // double-fired hardware key) landing after playback already changed
  // direction on its own would otherwise silently do the opposite of what
  // was asked — see the 2026-08-20 incident this guards: a stray extra
  // 'play' while already playing routed into togglePlay()'s connect branch
  // as an unwanted /resume, which is destructive on its own (see that
  // route's own comment) on top of firing in the wrong direction here.
  setHandler('play', () => {
    if (!playback.isPlaying) void playback.togglePlay()
  })
  setHandler('pause', () => {
    if (playback.isPlaying) void playback.togglePlay()
  })
  setHandler('stop', () => {
    if (playback.isPlaying) void playback.togglePlay()
  })
}

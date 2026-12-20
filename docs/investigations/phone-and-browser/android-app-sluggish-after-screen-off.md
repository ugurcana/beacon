# FIXED - Android app: sluggish for a while after a long time with the screen off

**Opened 2026-12-06, seen once. Measured and fixed 2026-12-19; a second cause
(lookups piling up while hidden) fixed 2026-12-20.** A playlist
had played for about 15 minutes with the screen off. On unlocking, with the
app already on screen, the heart on Now Playing seemed to do nothing for
several presses, and opening an artist took a few seconds. A few minutes
later everything was quick again. The user's own description later was
"sluggish at times, not always - the slowdowns usually come later".

## The heart

The heart waited for two round trips - the favorite, then a reload of every
starred artist, album and song - before it changed, so on a slow moment it
looked dead and was pressed again. A heart now changes at once and later
presses are sent in order (`toggleFavorite()` in `stores/library.ts`).

## The cause: the page used a whole CPU core while playing

Measured on a Pixel 9a (Android 17, WebView 159) over wireless `adb`, the app
in the background, playing a 1,227-song queue, nothing on screen:

| | before | after |
| --- | --- | --- |
| WebView renderer process, `top` | 80-110% of a core | 7-10% |
| Renderer CPU time | 4 min 19 s in 5 min 30 s | 3.8 s in 60 s |
| Page task time (DevTools `Performance.getMetrics`) | 14.7 s per 15 s | 3.8 s per 15 s |
| App process (ExoPlayer, AAC decode, bridge) | ~13-18% | ~13% (unchanged, normal) |

`dumpsys gfxinfo` showed no frames drawn, so it was script, not rendering.
A CPU profile put ~11 of the 15 s in Vue's `traverse()` (`ownKeys`/`get`/
`track` under a watcher's `run`), and 0.4 s in `persistNow`.

Pinia's `$subscribe` is a **deep** watch of the store's whole state. The
playback store holds the queue twice (`queue`, and `originalQueue` for
unshuffling) - 1.4 MB of state at 26 fields a song - and its position
changes four times a second from the app's ticks (`PROGRESS_INTERVAL_MS`).
Three always-on subscribers - `persistOnChange()` and both `mediaSession.ts`
paths - each walked every field of every song on every tick. The debounce in
`persistOnChange()` limited the writes, not the walk. The longer the queue,
the slower the phone: a cost that grew with use, which is the "later".

On top of that, `persistNow()` serialised the full 1.4 MB snapshot once a
second while playing (80 ms of `JSON.stringify` on the phone).

Fix (2026-12-19):

- `stores/playback/watchState.ts` `onStateChange()` replaces those three
  `$subscribe` calls: a watch of `$state` two levels deep (the fields, and
  the items of lists - a queue's order and length - not each song's own
  fields), plus a deep watch of `currentSong` where the notification's heart
  needs the song's `starred`.
- `persistence.ts` keeps both queues' JSON between writes, made again for new
  arrays or after `markQueuesChanged()` (a one-level watch of both queues).

`stores/remoteControl.ts` and `stores/party.ts` still use `$subscribe` on the
playback store. They only run with the remote or party mode on.

## Returning to the app, after the fix

Recorded 90 s around an unlock after a long time off screen (page kept, not
reloaded): ~20 requests at the moment of return, all answered within 1.4 s
except outside lookups (lyrics 3.4 s, artist pictures 4 s), which nothing
waits on. 250 ms of script in the first second, then 100-200 ms a second -
mostly Now Playing's canvas. Longest task 177 ms. The heart: 101 ms for
`star`, 96 ms for the starred reload. Scrolling the 1,227-song queue was the
busiest stretch (400-650 ms of script a second, a dozen cover-art batches),
still without a visible stutter.

Left over, small: the snapshot is still written whole (one 1.4 MB `setItem`
a second while playing, ~250 ms in the first 10 s after return);
`getPlayQueueByIndex` fetched 7 times in 90 s, sometimes twice within
100 ms; lyrics and song details fetched twice at once on return.

## Second cause, after an hour away: a backlog of lookups

**Seen and fixed 2026-12-20.** After about an hour with the screen off the
app still played, but on return cover art took ~20 s, and Now Playing's
waveform and the queue's covers were missing. Everything was normal again
after ~45 s.

The hidden page keeps running script and keeps getting the app's events, but
the WebView holds its network requests until it is visible. Now Playing and
the waveform react to each new song, so every song played while hidden queued
its waveform, artist lookup, artist picture, lyrics, cover and song details.
The server log of the return: 288 requests in 95 s for ~17 songs, waveforms
~1.8 s each and artist lookups 6-20 s each, on Chrome's 6 connections to the
server. The current song's requests waited behind them (DevTools showed
requests made while hidden waiting ~27 s to be sent). Connections were fresh
and the server answered quickly once asked: a backlog, not stale sockets.

Fix: `services/androidHiddenPause.ts`, installed from `main.ts`, Android app
only. It pauses the effect scopes of `NowPlayingView` and `SongWaveform` while
the page is hidden. A paused scope queues its watchers, and on resume each runs
once with the latest value, so the return makes one song's lookups, not every
song's. It is a global mixin chosen by component name, so the two views, which
upstream changes often, stay untouched. Desktop and the browser need none of
this: their pages are not held back while playing.

After the fix, an unlock after ~45 min (17 songs): 121 requests, almost all
from the user's own taps (next, opening the queue); cover art, artist picture
and waveform for the current song within 1-3 s; 3.9 s of script in 2 min,
longest task 97 ms.

Still held while hidden: scrobbles and "now playing" reports. They all arrive
on return (34 for 17 songs) and none are lost, but the scrobble call sends no
time, so the server records the return time as the play time; and if Android
kills the app before the return, the held ones are gone. Not changed here.

## Ruled out

- **Stale connections on return.** The server log shows fresh connections
  and quick answers; the wait was the queue in front of the current song.
- **The app's native side.** Per thread over 60 s: `MediaCodec_loop` (AAC
  decode) 3.1 s, `ExoPlayer:Playback` 2.3 s, binder 1.1 s, the main thread
  with the bridge 0.45 s. Ordinary playback.

## Why the test suite did not catch it

It is a cost, not a wrong answer: every subscriber still did the right thing,
only too often over too much. The unit tests mock the store with a few
fields and a short queue, and jsdom has no CPU budget. What found it was a
profile on the phone with a real library.

## How it was measured

Wireless `adb` from a container (`adb pair`, then `adb connect` on the
*connect* port - pairing on that port fails with "protocol fault"). `top -H`
and `ps -o TIME+` deltas for CPU, `dumpsys gfxinfo` for frames. DevTools on a
dev build (`scripts/android-dev-build.sh`) through
`adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>`, driven
from a small CDP script: `Profiler.start/stop`, `Performance.getMetrics`,
`Network.*` events, and a `visibilitychange` binding to mark the return.

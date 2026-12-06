# fixed - Android app: the lock screen keeps an old radio title with the screen off

**Fixed 2026-12-06 (1.14.11).** Seen on the development phone (Android, the
app's own player) with a station that changes songs every few minutes. The
audio played on; the notification and lock screen kept the song that was on
when the screen went off. After unlocking, the page caught up within a few
seconds.

## What the hidden page does and does not get

Read with Chrome DevTools attached to the app's WebView over wireless `adb`
(a debug-enabled test build), the screen off, the station playing:

- **JavaScript keeps running.** The native player's position ticks reach the
  page four times a second as before - events the app pushes in with
  `evaluateJavascript` arrive whether the page is visible or not.
- **Timers do not.** A hidden page's `setTimeout`/`setInterval` are throttled
  hard, and for minutes on end with the screen off.
- **Network answers do not reach the page.** The 8-second title requests
  went out on time, but their answers were not handed to the page's code
  until the screen came back on. The page had asked for every new title and
  read none of them.

With the screen on, none of this shows: everything arrives.

## The fix, in three parts

All three are needed; each earlier attempt was one of them on its own.

1. **Polling driven by the player's ticks.** The web app deliberately stops
   asking for the title while its page is hidden (right for a browser tab
   nobody looks at). In the Android app, while a station plays on the phone,
   `pollRadioTitleInBackground()` (`stores/playback/lifecycle.ts`) asks every
   8 seconds from the native position ticks instead of a timer.
2. **The held title released by the ticks too.** A new title waits until its
   audio is heard (the buffer's length, up to 30 s); that hold was a timer.
   `releaseDueTitle()` (`stores/radioMetadata.ts`) is now also called from
   the ticks.
3. **The request made by the app.** `nativeGet()` (`services/nativeHttp.ts`)
   hands a same-origin GET to the app (`NativeHttp.kt`), which answers it as
   a bridge event - the one channel that reaches a hidden page. Used for the
   title (`fetchRadioMetadataRaw()`) and, since, for the notification's
   favorite heart.

Measured after the fix: three song changes in 20 minutes with the phone
dozing, the lock screen matching the station within the 30-second sampling
interval every time.

## Ruled out

- **Polling alone** (part 1, on `:7070` only, never committed separately):
  no change on the phone. The requests were made; their answers waited.
- **Polling plus the tick-released hold** (parts 1 and 2, same): no change,
  for the same reason. Kept, because both are still needed once the answer
  arrives.
- **"Android stops the page after a few minutes in doze"**: the page ran and
  polled throughout; the first reading, a minute in, looked healthy only
  because nothing had changed yet.
- **A stale page** (the app keeps its WebView across a swipe-away while
  playing, so a server update is not picked up): real, and it cost one round
  of testing, but not the cause - Force stop before each test from then on.

## Why the test suite did not catch it

jsdom has no hidden-page behaviour: timers and `fetch` work the same with
`visibilityState` set to `hidden`. The suites test what the code asks for
(`engine-wiring` checks the tick-driven polling, `star.test.ts` and the radio
metadata tests the native route) but cannot test what Android withholds.
Anything that must stay current with the screen off has to go through the
bridge, and that rule lives in `services/nativeHttp.ts` and `CLAUDE.md`.

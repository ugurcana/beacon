# open - Android app: sluggish for a while after a long time with the screen off

**Open since 2026-12-06, seen once, not measured.** A playlist had played for
about 15 minutes with the screen off. On unlocking, with the app already on
screen, the heart on Now Playing seemed to do nothing for several presses,
and opening an artist took a few seconds. A few minutes later everything was
quick again. The favorite had been saved.

## Part of it is understood

The heart waited for two round trips - the favorite, then a reload of every
starred artist, album and song - before it changed, so on a slow moment it
looked dead and was pressed again. A heart now changes at once and later
presses are sent in order (`toggleFavorite()` in `stores/library.ts`).
That explains the heart, not the artist page.

## Theory, not checked

What [the radio title case](android-radio-title-frozen-screen-off.md)
showed: with the screen off the hidden page's network answers and timers are
held back. After 15 minutes, unlocking would hand the page everything at once
- answers to whatever it asked while hidden (scrobbles, the periodic queue
save, a track change's lookups) and the throttled timers - while the
return-to-view refreshes start at the same moment (`refreshOnReturn()` in
`services/accountScopedStores.ts`, `checkServerQueue()` in
`services/playback/serverQueueSync.ts`). New requests would queue behind that.

## How to measure it

Wireless `adb` and DevTools on the app's WebView, as for the radio title
case: play a playlist with the screen off for 15 minutes, start a Network and
Performance recording just before unlocking, then open an artist. What to
read: how many requests are in flight at the moment of unlocking, how long
the artist page's own requests wait before they start (stalled/queueing
time), and how long the main thread stays busy.

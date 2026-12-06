# The Android app offers gapless and crossfade settings that do nothing there

**Status:** open, known since phase 1 (2026-12-06), small.

The app's native player does no local mix: `localMixWanted()` is false in the
Android app, so a song ends, the page starts the next one, and the phone
behaves as with transitions off. Settings still shows the transitions
section, and switching it on changes nothing on the phone (casting is
unaffected - the server mixes for the speakers).

Either hide the local half of the section in the app, or say under it that
it applies to casting only on this phone. Real gapless on the phone would be
ExoPlayer's own playlist (the next track queued natively), which is a bigger
change: the page would have to hand over the next track ahead of time.

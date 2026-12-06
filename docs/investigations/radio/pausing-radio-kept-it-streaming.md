# Pausing radio kept the station streaming (FIXED 2026-12-06)

**Symptom:** pressing pause on an internet radio station left Beacon's
connection to the station open. The station's own server went on showing a
listener for as long as the app sat paused — minutes, hours, until Beacon
was closed. Pressing play afterwards worked, so nothing in the app looked
broken.

Radio is live: there is no buffer worth keeping and nothing to resume, so
the only correct meaning of pause is "stop fetching it", and play means
"connect again, live". Songs are the opposite and were never part of this.

## Three ways the station stayed connected

1. **Local playback, relay mode (the default).** The app's `<audio>` element
   holds `GET /stream/radio-local`, and the relay
   (`core/radio_relay.py`) holds the station. `.pause()` on the element
   keeps its request open, so the relay has a subscriber forever. Even with
   that connection gone, the relay ends itself only when nothing has
   listened for `_ORPHAN_TIMEOUT_SECONDS` (90 s) *and*
   `SessionState._radio_relay_orphaned()` agrees — and that callback
   declines while the session is paused. The decline is deliberate and not
   wrong in itself: it exists so a speaker that paused its own transport
   (a Sonos auto-pausing seconds into a dispatch) keeps its relay for the
   `/resume` that follows.
2. **Local playback, "straight from the station" mode.** The element fetches
   the station itself and connect runs a separate title-only ICY watch.
   `.pause()` on a live stream is not a promise to stop downloading, and
   the watch runs until told to stop.
3. **Casting.** `/pause` stopped the device's transport. The device then
   closed its connection to the relay, but the relay was left in exactly
   the paused-decline state above, so it went on fetching the station.

## What was done

Pause now ends it explicitly rather than waiting for a timeout to decide:

- **Backend `/pause`** (`routes/playback.py`) calls `stop_radio_relay()`
  when `radio_info` is set — the same teardown `/stop` uses, minus clearing
  the station. `radio_info` and the paused clock stay, so the app keeps
  showing the station (paused) and `/resume` knows what to start again.
- **Backend `/resume`** starts a fresh relay before re-dispatching the
  device, under the quality settings the station was cast with (kept on the
  session in `radio_relay_settings`, since the relay that held them is
  gone). Direct-to-device casts never had a relay and are untouched; a
  relay that is still there (the self-paused-device case) is left alone.
- **Frontend togglePlay** (`stores/playback/transport.ts`): pause on a
  station calls a new `pauseLocalRadio()` instead of `engine.pause()`.
  That does `engine.stop()` — `removeAttribute('src')` plus `load()`, so
  the fetch and the reconnect ladder really go — and tells the backend via
  the existing `POST /radio-metadata/stop`, which stops the title-only
  watch *and*, with no cast device in the picture, the local relay.
  Play is the existing `startLocalRadio()`: a fresh connection, live.
- **External pause** (`stores/playback/lifecycle.ts`, the browser pausing
  the element by itself) follows the same rule, or a Bluetooth disconnect
  would recreate the bug from the other side.
- **`/stream/radio` while paused** (`routes/stream.py`) answers 204 instead
  of falling into its re-encode fallback. With the relay gone, a paused
  device that reopened its URL (a transport-problem redispatch, its own
  retry) would have found no relay to subscribe to and opened a fresh
  connection to the station — the same streaming by a different route.
  `/resume` starts the relay and re-dispatches, so nothing is lost.

## Ruled out

- **Shortening the orphan timeout for paused sessions.** The timeout is
  90 s because two existing recoveries need to finish inside it (a Sonos
  redispatched every 30 s at most, plus its own 5–11 s startup buffer). Any
  value short enough to feel like "pause stops it" cuts off a device that
  is about to come back.
- **Deleting the "decline while paused" rule.** It is still the right
  answer for a pause this backend did not order — the device stopped its
  own transport, and `/resume` follows within seconds. Pause now tears the
  relay down before that question is ever asked, so the rule no longer
  covers the reported bug either way. Kept, with its comments rewritten to
  say what it now covers.
- **A dedicated `/radio-metadata/pause` endpoint.** `/radio-metadata/stop`
  already stops both things a paused local station has connected (the watch
  and, outside casting, the relay), and the station itself is the app's
  state to keep. One fewer route to keep in step.

## Unfinished

The last title and per-track cover are cleared with the relay, so a paused
station shows its name and logo but no "now playing" line until play
connects again. Deliberate — a live station's last title stops being true
the moment it is no longer being heard — but it is a visible difference
from pausing a song.

A pause ordered by another client is already covered (all clients share the
connect session, and /pause is the backend's own), but there is no test
driving the phone remote's pause button end to end; it routes into the very
same `togglePlay()` → `/pause` path those tests cover.

A cast device with no native pause that stops its own transport *and* the
user then never comes back keeps its relay until the 90 s orphan timeout and
the decline cycle never settles — unchanged from before, and left alone on
purpose (see Ruled out).

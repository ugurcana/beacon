# Android: playback stops for good when the connection drops

**FIXED** (2026-12-25, unreleased). Reported after a week of travelling with
patchy reception: playback stops when the connection goes and does not come
back with it.

## Causes

1. `PlaybackService` passed every `isPlaying=false` on as an external pause.
   ExoPlayer reports that for running dry too. For a station the page then
   calls `pauseLocalRadio()`, which stops the player: nothing left to resume.
2. Its own retry ladder ended after 8 attempts (~75 s in all, with
   ExoPlayer's own retries in between), and nothing tried again later.
3. Only ExoPlayer's default 50 s were loaded ahead, and nothing of the next
   song, so every dead zone longer than that ran into 1 or 2.

## Measured

Emulator (API 35) against a throwaway server, Wi-Fi and data switched off
with `svc`:

| Case                                   | Before                  | After                            |
| -------------------------------------- | ----------------------- | -------------------------------- |
| Radio, 25 s without a connection       | stopped for good        | back 5 s after the connection    |
| Next song pressed offline, long outage | given up on after ~75 s | plays (preloaded), or waits      |
| Original file cut off mid-download     | -                       | goes on at the same second       |
| Transcode cut off mid-download         | -                       | goes on at the same second       |
| Song ends offline, screen off          | -                       | next one plays from the phone    |
| Loaded ahead of a 4-minute song        | 50-75 s                 | all of it, plus three more songs |

## Ruled out

- connect's 416 on a byte resume of a transcode: a real fault in the app (it
  is not among the errors the old ladder retried), but the reports were about
  original files and radio.

## Trying it again

The emulator's own `network speed` does not slow its Wi-Fi. To cut a song off
in the middle of its download, slow the server's side instead (`tc qdisc add
dev eth0 root tbf rate 600kbit ...` in its network namespace).

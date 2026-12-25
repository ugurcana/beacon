# Beacon for Android

A small native shell around Beacon's own web UI. The WebView loads the server
you already run, so the interface and its updates come from the server; only
playback is native. ExoPlayer runs in a `MediaSessionService`, with the
notification, lock-screen controls, Bluetooth/headset buttons, audio focus
and screen-off playback handled by Android. Every button, the notification's
favorite heart included, is handed to the page as an event while the page
is there; the page owns the queue and decides what it means.

## What it is not (phase 1)

No offline downloads, no Android Auto, no equalizer on the phone, no in-app
APK self-update. Casting works because it is still the web UI talking to the
same server. Crossfade/gapless local mixes are off in the app, so local
playback behaves as with transitions switched off.

The app has two screens: **This phone** (the server's own web UI, as above)
and **Desktop remote**, a second WebView on the remote-control page of the
Beacon desktop app you run at your desk. The desktop's page is served by the
desktop's own backend, so nothing about it lives in this repository. The two
WebViews are both kept alive - switching between them reloads neither and
never touches playback. Only the server's WebView ever gets the
`BeaconAndroid` JavaScript interface; see `WebViewRole.kt`.

## Build it locally

Needs JDK 17+ and Android SDK 35. The Gradle wrapper is committed, so no
Gradle installation is needed.

```bash
cd android
./gradlew assembleDebug
```

The APK is `android/app/build/outputs/apk/debug/app-debug.apk`.

The project reads its version from the repository's `package.json`; there is
no second version number to bump.

If the host has neither JDK nor SDK, the same build works in the maintained
SDK image:

```bash
docker run --rm --user "$(id -u):$(id -g)" \
  -e HOME=/tmp -e GRADLE_USER_HOME=/tmp/gradle \
  -v "$PWD":/repo -w /repo/android \
  ghcr.io/cirruslabs/android-sdk:35 \
  bash -lc "./gradlew --no-daemon assembleDebug testDebugUnitTest lint"
```

## Local test builds

For trying a change on a phone without a GitHub release:

```bash
scripts/android-dev-build.sh <keystore-dir> <out-dir>
```

It builds the release variant in the SDK image, signs it with
`<keystore-dir>/beacon-release.jks` (the password is read from the
keystore folder's `README.txt` and handed to Docker through a private env
file, never the command line) and writes `<out-dir>/beacon.apk`. Each run
takes the next dev build number for the current version: `versionCode` is
`major·1000000 + minor·10000 + patch·100 + dev build`, so a test build
installs over the release it is based on, and the next release installs over
every test build. A dev build also turns on WebView debugging
(`BuildConfig.DEV_BUILD`), so `chrome://inspect` or a DevTools client over
`adb` can attach to the page.

A change to the page (anything under `src/`) needs the server rebuilt too -
the app loads the page from there.

## With the screen off

The page keeps running and receives the bridge's events, but Android
throttles its timers and holds back the answers to its own network requests
until the screen comes on. Anything that has to stay current in the
background therefore goes through the app: the bridge's `httpGet`
(`NativeHttp.kt`, same-origin GETs only) answered as an `httpResult` event,
and ticks from the native player in place of timers. The case that found
this is in
`docs/investigations/phone-and-browser/android-radio-title-frozen-screen-off.md`.

## Without a connection

The player loads the whole song (up to 48 MB in memory) rather than
ExoPlayer's 50 s, and keeps what it plays in `SongCache` (512 MB in the
app's cache folder, the longest unused go first). The page names the next
three songs (`services/androidPreload.ts`, the bridge's `preload`), and
`SongPreloader` fetches them whenever the player itself has nothing to load.
A song is recognised by server, id and quality (`SongStream`), not by its
URL, which carries login tokens.

A lost connection leaves the player buffering and retrying at most 5 s apart
(`StreamRetryPolicy`), for up to 3 minutes. Two things to know:

- Buffering is not a pause. ExoPlayer's `isPlaying` is false for both, and
  telling the page "paused" made it stop a station for good.
- A transcode cannot be continued by byte (connect answers 416). It is asked
  for again from the second it was heard to (`resumeTranscode()`), and is
  cached only as a whole.

## Signing

The release keystore is the maintainer's, and is never committed. Do not
create a new one for an existing installation: Android only installs an
update over the same app when the signing key is the same.

For a fresh keystore, the exact command is:

```bash
keytool -genkeypair -v \
  -keystore beacon-release.jks \
  -alias beacon \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Beacon"
```

Then add the four repository secrets:

```bash
base64 -w0 beacon-release.jks          # Linux
base64 -i beacon-release.jks | tr -d '\n'   # macOS
```

```bash
base64 -w0 beacon-release.jks | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEYSTORE_PASSWORD
gh secret set ANDROID_KEY_ALIAS
gh secret set ANDROID_KEY_PASSWORD
```

The workflow expects these names exactly: `ANDROID_KEYSTORE_BASE64`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
Gradle receives the same values as `ANDROID_KEYSTORE_PATH`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`
(variables, not files in the repository).

To build a signed release locally:

```bash
cd android
ANDROID_KEYSTORE_PATH=/absolute/path/beacon-release.jks \
ANDROID_KEYSTORE_PASSWORD=... \
ANDROID_KEY_ALIAS=beacon \
ANDROID_KEY_PASSWORD=... \
./gradlew assembleRelease
```

## Publish it

Run **Publish Android (Manual)** from GitHub Actions. It creates or reuses the
same draft release as the desktop builds (`v<package.json version>`) and
uploads `Beacon-<version>-android.apk` there.

## Install it

1. Download the APK to the phone.
2. Allow installing unknown apps for the browser or file manager that opens
   it (Android Settings → Apps → Special app access → Install unknown apps).
3. Open the APK and install.
4. Start Beacon, enter the address you open Beacon at in a browser
   (`http://192.168.1.10:7070`, a Tailscale address, or an https one), and
   press **Connect**.

The address is remembered. The app checks `<address>/build.json` before
saving, so a typo or a different server answers with a readable message.
**Change server** is on the load-error screen and on the long-press app
shortcut.

## Control a desktop

**More → Control desktop** in the app's own UI, or the **Control desktop**
long-press shortcut, switches to the remote-control page of the Beacon desktop
app on your computer. Pair it the first time by scanning the QR code in the
computer's Settings → Remote control, or by pasting its link. The remote
page keeps the pairing password in its own web storage; the app keeps a
second copy, encrypted with a key in the phone's keystore, for its own
connection to the desktop (below). A long-press on the Beacon logo in
either page's top bar switches between the two (the remote page gets a
one-method `BeaconAppSwitch` interface for that, never the player bridge); a
badge on the logo shows which side is on screen. The back button also returns
once the remote page has nothing to go back to. **Pair again** and **Forget
desktop** are in the More page's Control desktop row menu (a native dialog).

Pairing a different computer replaces the old one and deletes the old one's
stored pairing. Turning Remote control off on the computer leaves the phone
using a stale password; the remote page then shows its own PIN screen, which
is fine.

### The desktop in the media notification

While the phone itself is not playing, the media notification, lock screen,
headset buttons and volume keys follow the desktop as soon as it plays:
play/pause, next/previous, seeking, the heart, and the volume keys move the
desktop's volume (or its cast speaker's, as the remote page's slider does)
in 5 % steps. The phone's own playback always takes the session back.

The page cannot do this with the screen off, so `PlaybackService` listens
to the desktop itself (`DesktopLink`: `GET /remote/events?compact=1`, which
leaves out the queue and sends position-only changes at most every 5 s, and
`POST /remote/command`), and shows it through a second Media3 player
(`DesktopPlayer`) that declares itself remote playback. The stream runs
while the app is on screen, or while the notification shows the desktop and
it played (or was pressed) in the last 10 minutes.

Not yet verified on a phone: the volume keys with the screen off or the app
in the background (Android 12 and later limit them for remote sessions), and
how quickly the lock screen catches up after the phone has slept.

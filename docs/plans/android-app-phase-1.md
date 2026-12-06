# Beacon for Android — phase 1 notes

**Status:** shipped in 1.14.9 and in use; tested on a real phone from
1.14.10 on - see [On the phone](#on-the-phone-11410-onwards) at the end for
what that settled. The sections before it are the build notes as written
before any device was available.

Worked on `dev/remote-pairing-persist` from a clean tree. Nothing was
committed or pushed, and no `gh` command touched the GitHub repository.

## What was built

A small native Android app in `android/` (Kotlin, Gradle Kotlin DSL, one
`app` module). It loads the configured Beacon server's own web UI in a
WebView and plays audio through a Media3/ExoPlayer `MediaSessionService`
instead of the WebView's `<audio>` element. The web frontend detects the
bridge and swaps its audio engine for one that talks to the native player.

The four milestones are all in place:

- **M1** first-run address screen with a real `/build.json` check,
  remembered address, same-origin navigation with external links sent to
  the browser, native error view with Retry/Change server and an app
  shortcut, cleartext allowed, edge-to-edge insets handled.
- **M2** `PlaybackService` with ExoPlayer, wake/Wi-Fi lock, media audio
  attributes, audio focus, becoming-noisy handling, `BeaconAndroid` bridge,
  progress/duration/buffer/playing/paused/ended/error/reconnecting events,
  media buttons routed to JavaScript, and next/previous visibility driven by
  the store.
- **M3** `PlaybackEngine` interface + `NativeAudioEngine`, `getAudioEngine()`
  selection, local mix gate, Android metadata/commands and remote button
  routing in `mediaSession.ts`, tests.
- **M4** the WebView is not paused while audio is playing; it is paused when
  nothing plays. Queue advancement is left to the page's JavaScript, with
  the service keeping the process alive.
- **M5** `Publish Android (Manual)` workflow, `android/README.md`, help page,
  changelog entry.

## Files added

Android project (all new):

- `android/settings.gradle.kts`, `android/build.gradle.kts`,
  `android/gradle.properties`, `android/app/build.gradle.kts`,
  `android/app/proguard-rules.pro`
- `android/gradlew`, `android/gradlew.bat`,
  `android/gradle/wrapper/gradle-wrapper.jar`,
  `android/gradle/wrapper/gradle-wrapper.properties`
- `android/README.md`
- `android/app/src/main/AndroidManifest.xml`
- `android/app/src/main/java/io/github/ugurcana/beacon/`
  - `MainActivity.kt` — first run, WebView, navigation, error view, insets
  - `PlaybackService.kt` — MediaSessionService, ExoPlayer, notification,
    events, media-button routing
  - `BeaconBridge.kt` — the `@JavascriptInterface` surface
  - `BridgeHub.kt` — the service's path back to the WebView
  - `BridgeJson.kt` — event/state JSON
  - `RemoteCommand.kt` — remote action names and routing fallback
  - `ServerAddress.kt` — address validation and origin comparison
  - `ServerPreferences.kt` — remembered server address
- `android/app/src/main/res/...` — strings, colours, theme, network security
  config, app shortcut, adaptive icon (Beacon's existing `build/icons` art),
  density mipmaps
- `android/app/src/test/java/io/github/ugurcana/beacon/`
  - `ServerAddressTest.kt` — validation and same-origin rules
  - `BridgeJsonTest.kt` — event/state wire format
  - `RemoteCommandRouterTest.kt` — command names and JS/fallback routing

Frontend:

- `src/renderer/src/services/platform.ts` — `isAndroidApp()`
- `src/renderer/src/services/playbackEngine.ts` — the shared engine surface
- `src/renderer/src/services/nativeAudioEngine.ts` — bridge-backed engine
- `src/renderer/src/services/androidRemote.ts` — remote-event dispatcher
- `src/renderer/src/services/__tests__/nativeAudioEngine.test.ts`
- `src/renderer/src/services/__tests__/engineSelection.test.ts`
- `src/renderer/src/services/__tests__/mediaSession.android.test.ts`

Docs and CI:

- `.github/workflows/publish-android.yml`
- `docs/help/guides/android-app.md`
- `ANDROID_NOTES.md` (this file)

## Files changed

- `src/preload/index.d.ts` — `BeaconAndroid` and `__beaconAndroidEvent`
  window declarations
- `src/renderer/src/services/audioEngine.ts` — implements `PlaybackEngine`;
  `getAudioEngine()` chooses native on Android
- `src/renderer/src/services/mediaSession.ts` — Android branch: native
  metadata/commands instead of `navigator.mediaSession`, remote events go
  through the same store actions
- `src/renderer/src/stores/playback/local.ts` — local mix/crossfade off in
  the Android app
- `src/renderer/src/stores/__tests__/playback.transitions.test.ts` — test
  for that gate
- `CHANGELOG.md` — one `[Unreleased]` Added line
- `docs/README.md` — help index row
- `.gitignore` — Android build output, keystore and Gradle caches

`connect/` was not touched.

## How to build and install

Debug:

```bash
cd android
./gradlew assembleDebug
# android/app/build/outputs/apk/debug/app-debug.apk
```

The debug build has applicationId `io.github.ugurcana.beacon.debug`, so it
can sit next to a release build. The release applicationId is
`io.github.ugurcana.beacon`.

On a host without JDK/Android SDK (this host), this is the command used:

```bash
docker run --rm --user "$(id -u):$(id -g)" \
  -e HOME=/tmp -e GRADLE_USER_HOME=/tmp/gradle \
  -v "$PWD":/repo -w /repo/android \
  ghcr.io/cirruslabs/android-sdk:35 \
  bash -lc "./gradlew --no-daemon assembleDebug testDebugUnitTest lint"
```

Release signing is read from `ANDROID_KEYSTORE_PATH`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
`ANDROID_KEY_PASSWORD`. Without them a release build is unsigned. The
workflow creates the temporary keystore from `ANDROID_KEYSTORE_BASE64`, uses
the existing secrets, and uploads `Beacon-<version>-android.apk` to the same
draft release as the desktop builds.

Install by sideloading the APK (enable "install unknown apps" for the
browser/file manager that opens it), then enter the server address on first
start. The app checks `<address>/build.json` before saving.

## Verified

- **Android build, tests and lint:**
  - `./gradlew --no-daemon assembleDebug testDebugUnitTest lint` →
    BUILD SUCCESSFUL (JDK 21, Android SDK 35, Gradle wrapper 8.11.1).
  - `./gradlew --no-daemon assembleRelease testReleaseUnitTest lint` →
    BUILD SUCCESSFUL (unsigned locally; the workflow signs it).
  - Debug APK built: `android/app/build/outputs/apk/debug/app-debug.apk`
    (~5.7 MB).
- **Frontend:** the exact command from the brief passed:
  `prettier --check`, `oxlint`/`eslint`, `vue-tsc --build`, and
  `pnpm test:unit` → 399 test files, 4853 tests passed.
- **Backend:** not run, because `connect/` was not changed.

I did **not** run the GitHub workflow (not allowed) and did **not** verify it
on Actions. Its YAML parses, and its steps mirror `_ensure-release.yml` /
`_publish-electron.yml`.

## What I could not verify

No Android device and no emulator were available, so the following remain
manual tests for the user:

1. Queue of three short tracks with the screen off: all three play in
   sequence (this is the M4 JS-in-background question).
2. A radio station for 10+ minutes with the screen off.
3. Bluetooth/headset next/previous with the screen off.
4. A phone call pauses playback, and the app resumes or stays paused
   correctly afterwards.
5. The notification's next/previous buttons appear/disappear with
   `hasNext`/`hasPrevious`, and lock-screen seeking works.
6. Notification permission on Android 13+, and the foreground-service
   notification itself.
7. First-run `/build.json` check against a real Docker/web deployment.
8. Sideloading and launch on a real launcher, including the long-press
   "Change server" shortcut.

If JS turns out not to run reliably in the background, the planned fallback
is a `queueNext(url, …)` bridge method so ExoPlayer advances on its own and
reports `trackadvanced`; that is deliberately **not** implemented because it
was not needed to make the build work and could not be verified here.

## Deviations from the brief, and why

1. **Media3 1.9.4 instead of the newest stable (1.11.1).** Media3 1.10+
   declares `minCompileSdk=36`; the available SDK image and the brief's
   target are SDK 35. 1.9.4 is the newest line that builds against 35.
   AGP 8.9.3, Gradle 8.11.1 and Kotlin 2.1.20 are used.
2. **No ActionBar overflow menu.** The app uses a no-ActionBar platform
   theme, so there is no action bar to hang a menu on. The error screen has
   its own native overflow button (`More actions`) with Retry and Change
   server, plus visible Retry/Change server buttons. The `android:`
   long-press shortcut "Change server" is implemented as required.
3. **Cleartext is permitted globally.** The address is typed by the user and
   can be any LAN/Tailscale name, so a fixed domain list is impossible. The
   network security config allows cleartext and also trusts user-installed
   CAs (for a self-signed `https` server); both are documented in the config
   comments.
4. **`setAvailableCommands` only updates trusted controllers.**
   Media3 1.9.4 has `DEFAULT_SESSION_COMMANDS` but no
   `DEFAULT_UNTRUSTED_SESSION_COMMANDS`; untrusted controllers keep the
   read-only command set they connected with. The notification, lock screen,
   Bluetooth and headset are trusted, which is what this needs.
5. **Local mix is disabled, previews are not.** `localMixWanted()` returns
   false in the Android app, so song-by-song playback behaves as with
   transitions off. Album/playlist previews still use connect's preview
   stream through the native `playFrom`/`play` path; disabling those too
   was not asked for and they do not need Web Audio.
6. **The web-side code must be redeployed.** As the brief says, the app
   loads the server's UI, so `platform.ts`, `nativeAudioEngine.ts` and the
   `mediaSession.ts` branch only reach the phone after the Docker image (or
   the server's `out/web`) is rebuilt and deployed.
7. **Debug app id has `.debug`.** This is standard AGP practice and lets a
   debug apk coexist with a release apk. The release id is exactly
   `io.github.ugurcana.beacon`.
8. **Release APK name in the workflow** is produced by copying
   `app-release.apk` to `Beacon-<version>-android.apk`; a local unsigned
   build is `app-release-unsigned.apk`.

## Open questions / next steps

- Confirm on a real device that the WebView's JavaScript keeps advancing the
  queue with the screen off. If it does not, implement the `queueNext`
  fallback described above.
- Native artwork loading uses `HttpURLConnection` with the cover URL's token
  and session query parameters. If a deployment puts Beacon behind
  forward-auth that requires a cookie, native artwork may not load (the
  WebView owns those cookies). The web UI's own images are unaffected.
- Settings still offers gapless/crossfade on Android, but it has no effect
  locally. Hiding or annotating it in the Android app would be a small UI
  follow-up.
- Phase 2 items from the brief (in-app APK self-update, Android equalizer,
  Android Auto, offline downloads, a native desktop-control switcher) are
  untouched.

## Changes made in review

- Lock-screen/notification artwork for radio: the current track's cover
  when the station sends one, else the station logo, both through connect
  so they stay on the server's origin.
- Only top-level navigation is held to the server's origin; the external
  source view's sandboxed iframe loads in place instead of being thrown out
  to the browser.
- A top-level page from another origin that slips past
  `shouldOverrideUrlLoading` is blanked at once (interface removal only
  takes effect on the next load) and the error view is shown; Retry always
  does a fresh `loadServer()` so the bridge is attached again.
- Artwork downloads stop at the size cap instead of buffering the whole
  body first.

Known limitation: `addJavascriptInterface` is visible to every frame,
including the external source view's sandboxed iframe. Moving the bridge to
`WebViewCompat.addWebMessageListener` with an origin allow-list would close
that; it needs an async bridge protocol, so it is left for phase 2
([backlog](../backlog/android/player-bridge-visible-to-iframes.md)).

## On the phone (1.14.10 onwards)

What the first real use settled, against the lists above:

- **No notification, and the queue stopped after the first song (1.14.9).**
  Nothing had connected a `MediaController` to the session, and Media3 only
  posts the notification - and keeps the service in the foreground - for a
  session with a connected controller. The queue stopping went away with
  the same fix. `MainActivity` now
  connects one (`connectToPlayer()`), and `PlaybackService` also calls
  `addSession()` itself. Fixed in 1.14.10.
- **The M4 question is answered: JavaScript does advance the queue with the
  screen off.** Three songs and more in a row, phone locked; the `queueNext`
  fallback is not needed.
- **Verified on the phone:** the notification and lock-screen controls
  (play/pause, previous/next, artwork), next from Bluetooth headphones, and
  radio with the screen off for 20+ minutes. Not yet: a phone call,
  unplugging headphones, seeking from the lock screen.
- **A hidden page gets no network answers.** With the screen off the
  WebView keeps running JavaScript and receives the bridge's events, but its
  timers are throttled and the answers to its own requests are held back
  until the screen comes on. Anything that must stay current in the
  background goes through the app instead (`NativeHttp.kt`,
  `services/nativeHttp.ts`): the radio title on the lock screen, and the
  notification's favorite heart. The case is in
  [investigations](../investigations/phone-and-browser/android-radio-title-frozen-screen-off.md).
- **Swiping the app away does not reload its page** while it plays (the
  service keeps the process). After a server update, Force stop - or the
  page's own "new version" notice - picks it up.
- **Local test builds** (`scripts/android-dev-build.sh`, see
  `android/README.md`) sign with the release key and number themselves into
  the last two digits of `versionCode`, so they install over releases and
  the other way round. `DEV_BUILD` turns on WebView debugging, which is how
  the investigation above was done.
- **Added since:** Control desktop
  ([its own notes](android-control-desktop.md)), live radio titles and a
  favorite heart in the notification.

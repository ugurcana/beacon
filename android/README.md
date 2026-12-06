# Beacon for Android

A small native shell around Beacon's own web UI. The WebView loads the server
you already run, so the interface and its updates come from the server; only
playback is native. ExoPlayer runs in a `MediaSessionService`, with the
notification, lock-screen controls, Bluetooth/headset buttons, audio focus
and screen-off playback handled by Android.

## What it is not (phase 1)

No offline downloads, no Android Auto, no equalizer on the phone, no in-app
APK self-update. Casting works because it is still the web UI talking to the
same server. Crossfade/gapless local mixes are off in the app, so local
playback behaves as with transitions switched off.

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

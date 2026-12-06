# "Control desktop" in the Beacon Android app

Worked on `dev/remote-pairing-persist`. Nothing committed or pushed, no `gh`
command run, no keystore or signing material touched, debug builds only.

## What it is

The Android app used to do one thing: load the Beacon *server's* web UI and
play on the phone. It now has two screens and switches between them without
losing either:

- **This phone** - the existing server WebView, unchanged.
- **Desktop remote** - a second WebView on the desktop Beacon app's own
  remote-control page (`http://<desktop>:<port>/remote/app/`, served by the
  desktop's connect backend). Created on first use and kept alive, so going
  back and forth reloads neither page and never touches playback.

A slim native bar sits above the remote page: back arrow + **This phone** on
the left, **Desktop remote** in the middle, an overflow with **Reload**,
**Pair again** and **Forget desktop** on the right. The server screen has no
bar and looks exactly as before.

Getting there: the web UI's More page has a new **Control desktop** row (only
in the app, only when the installed bridge has the method), plus a
long-press app shortcut. With no desktop paired, both open a native pairing
screen: scan the QR code from the desktop's Settings → Remote control with
Google's code scanner, or paste the link, with a reachability check before
anything is saved.

## Files

New (Android):

- `app/src/main/java/.../RemoteLink.kt` - pairing-link parsing and
  normalisation (`RemoteLinks`) and `DesktopRemoteLink`/`RemoteLinkResult`.
  Pure Kotlin, no Android types.
- `app/src/main/java/.../RemotePreferences.kt` - the remembered desktop, in
  its own `beacon_remote` preferences file (`remote_base`), separate from the
  server address.
- `app/src/main/java/.../RemoteReachability.kt` - the pairing probe:
  `GET <base>` on a plain thread, 5 s connect/read, a 2xx `text/html` is the
  only success.
- `app/src/main/java/.../WebViewRole.kt` - `SERVER` / `DESKTOP_REMOTE` and
  `attachesPlayerBridge`, the pure-function guard.
- `app/src/main/res/drawable/ic_arrow_back.xml`,
  `app/src/main/res/drawable/remote_bar_background.xml` (bar fill +
  hairline).
- `app/src/test/java/.../RemoteLinkTest.kt` - 10 tests.
- `app/src/test/java/.../WebViewRoleTest.kt` - 2 tests.

Changed (Android):

- `MainActivity.kt` - most of the work: the second WebView and its container,
  the native bar, the pairing screen, the remote error view, Back handling,
  the `ACTION_OPEN_DESKTOP_REMOTE` shortcut, `requestDesktopRemote()`, and
  `attachPlayerBridge()` as the single place the interface is ever attached.
- `BeaconBridge.kt` - `openDesktopRemote()`, one new `@JavascriptInterface`
  method; nothing existing changed.
- `BridgeHub.kt` - `attachDesktopRemoteHandler` / `detachDesktopRemoteHandler`
  / `requestDesktopRemote`, which hops to the main thread and re-checks the
  handler inside the post.
- `app/build.gradle.kts` - `com.google.android.gms:play-services-code-scanner:16.1.0`.
- `app/src/main/res/values/strings.xml` - English strings for the bar, the
  pairing screen and the remote error view.
- `app/src/main/res/values/colors.xml` - `beacon_surface`, `beacon_hairline`.
- `app/src/main/res/xml/shortcuts.xml` - the second static shortcut.
- `android/README.md` - the two screens and how to pair.

Changed (frontend):

- `src/renderer/src/services/platform.ts` - `canControlDesktop()`, a separate
  check from `isAndroidApp()` because the page is deployed independently of
  the APK.
- `src/preload/index.d.ts` - `openDesktopRemote?()` on `BeaconAndroidBridge`,
  deliberately optional.
- `src/renderer/src/views/mobile/MobileMoreView.vue` - the row, between Stats
  and Settings.
- `src/renderer/src/i18n/locales/{en,de,es,fr,it}.ts` - `mobile.controlDesktop`.
- `src/renderer/src/views/mobile/__tests__/MobileMoreView.test.ts` - one test.

Docs:

- `docs/help/guides/android-app.md` - "Controlling Beacon on your computer".
- `CHANGELOG.md` - `[Unreleased]` with the Added entry and the Changed line
  for Radio's tab (`d246f6f4`, which was missing its change-log line).

`connect/`, `src/main/` (Electron), the player and the notification are
untouched. No new permission is declared; `CAMERA` is not added (the code
scanner needs none).

**Not mine, left alone:** the working tree also contains changes to
`src/renderer/src/stores/playback/lifecycle.ts`,
`src/renderer/src/stores/radioMetadata.ts`,
`src/renderer/src/stores/__tests__/radioMetadata.test.ts` and
`src/renderer/src/stores/__tests__/playback.engine-wiring.test.ts` (background
radio-title polling on Android). They were already there when I started and
are somebody else's work in progress; I neither wrote nor reverted them. The
frontend suite passes with them in place.

## Decisions

**The interface guard is two things, not one.** `WebViewRole.attachesPlayerBridge`
is the rule; `attachPlayerBridge(view, role)` is the only function that calls
`addJavascriptInterface`, and it returns early unless the role asks for it.
The JVM test also greps `MainActivity.kt`: exactly one `addJavascriptInterface(`
call, inside that function, after the role check. That second half is there
because a stray second call site elsewhere would be invisible to a role test
and is exactly the regression the brief is worried about - the interface
belongs to the WebView, survives navigation, and could not be taken back from
a page already running. Both halves were checked by breaking the code (see
"Verified").

**The server page stays mounted and visible behind the remote screen.** Not
`GONE`, not destroyed. A `GONE` WebView has its timers throttled, and with the
screen off the *server* page is what starts the next song - that was the
whole of M4. The remote container is opaque and added on top, so the server
page keeps rendering, keeps its queue running, and is still covered for
touches. This is the one place the brief's "neither page reloads" needed a
little more than the obvious: not destroying is not enough if the page is
hidden.

**The full link is loaded exactly once, and only from a fresh view.** The
pairing fragment is a hash: loading
`.../remote/app/#/pair?password=…` into a document already at
`.../remote/app/` only moves within that document and the page's own
`consumePairingLink()` never runs. So a successful pairing destroys any
existing remote view and loads the full link into a new one; every later
open loads the base only if the view has never loaded anything. Only the base
is stored (`RemotePreferences`), never the password - the remote page keeps
that itself in its own origin's `localStorage`, which is what survives a
desktop's Remote control being turned off and on again.

**`WebStorage.deleteOrigin` needs a different origin spelling than
`ServerAddresses.originOf()`.** The latter drops the brackets from an IPv6
literal, which is right for comparing origins and wrong for naming one to
WebStorage. `RemoteLinks.storageOriginOf()` keeps them (`http://[fd00::1]:7070`).
Caught by its own test.

**Validation before the network round trip.** `Connect` parses first and
reports a mistyped link immediately; only a valid-looking link is probed. The
probe is its own class because it is the piece that needs Android, and
keeping it out of the activity keeps the parse/normalise/tests half pure.

**A 4xx from the probe says "not the remote page, check Remote control is
on".** The remote app answers 404 when the feature is disabled on the
desktop, and redirects `/remote/app` to `/remote/app/` (which
`instanceFollowRedirects` follows). 5xx is reported as the HTTP status it
was. A page that answers 2xx but is not HTML is refused as well.

**Errors are per screen.** The server page keeps loading behind the remote
screen, so either side can fail while the other is in front. `showError`
records an error for the screen that is not showing and the other one
redraws it on the way in, instead of a page failing in the background
slapping an overlay over what the person is doing.

**Back.** One `onBack()` body, reached through the deprecated
`onBackPressed()` override - a plain `Activity` on `minSdk 26` still routes
Back there, `ComponentActivity`'s `OnBackPressedDispatcher` is not available
without changing the base class, and the override is what the existing app
used. Lint accepts it with `@Deprecated` and no suppressions were added
around it. Order: pairing screen → cancel; first run with a server → back to
the page; remote screen → `canGoBack()`? go back : This phone; remote error
view → This phone; server screen → the old behaviour.

**The bridge route to the activity.** `BridgeHub` holds a `() -> Unit`, not
an `Activity`, set in `onCreate`, cleared in `onDestroy`. The bridge's
`openDesktopRemote()` is called on a WebView worker thread, so the hub posts
to the main looper and re-checks that the same handler is still installed
before calling it. The activity's own handler also checks
`isFinishing`/`isDestroyed`. `PlaybackService.kt` was not touched.

**`openDesktopRemote` is optional in the TypeScript declaration.** The More
page comes from the server, the bridge comes from the APK, and they are
deployed separately: a new page meets older apps in the field. The row is
shown only when the method exists, the call is `?.()`, and the existing
`nativeAudioEngine.test.ts` bridge stub (which builds every required member)
stays valid. `canControlDesktop()` is exported next to `isAndroidApp()`
rather than folded into it so the player's engine selection is not coupled
to this feature.

**The new bridge method is not exposed to the remote page.** It only exists
on the server WebView, same as every other bridge method; the remote page has
no interface at all.

## Verified

All commands run from the repository root, in the two containers from the
brief.

**Android** - `./gradlew --no-daemon assembleDebug testDebugUnitTest lint`:
`BUILD SUCCESSFUL` (JDK 21 in `ghcr.io/cirruslabs/android-sdk:35`, Gradle
8.11.1, AGP 8.9.3, Kotlin 2.1.20). Debug APK built. Unit tests: 27, 0
failures (`BridgeJsonTest` 4, `RemoteCommandRouterTest` 4, `RemoteLinkTest`
10, `ServerAddressTest` 7, `WebViewRoleTest` 2). Lint passes `abortOnError`;
its warnings are the pre-existing ones (dependency updates, the network
security config, launcher icon densities) plus `UseKtx`, of which the
existing code already had several.

**Frontend** - the exact brief command: `prettier --check` clean, `oxlint`
0 warnings/0 errors, `eslint` clean, `vue-tsc --build` clean, `pnpm test:unit`
**399 files / 4861 tests passed** (including the four pre-existing
radio-title files listed above).

**Mutation checks** (a green test that cannot fail is not a test):

- `WebViewRole.DESKTOP_REMOTE.attachesPlayerBridge` forced to `true` →
  `WebViewRoleTest` fails.
- A second `addJavascriptInterface` added in `ensureRemoteView` →
  `WebViewRoleTest` fails, with the "only attached by attachPlayerBridge"
  message.
- `canControlDesktop()` reduced to `isAndroidApp()` → the More-view test
  fails on the "bridge has no method yet" branch.
- `RemoteLinks` changed so `/remote/app` no longer normalises → its test
  fails. (The IPv6 bracket bug above was found by the test, not by
  inspection.)

`node_modules` and `.pnpm-store` were removed afterwards.

## What I could not verify

No Android device and no emulator here, so none of the following ran. They
are the manual checks worth doing on the real phone:

1. Pairing with the QR scanner end to end (Play services present, scanner
   module downloaded on first use), and the "scanner unavailable" path on a
   de-Googled phone.
2. Pasting both forms of link (with and without the `#/pair?` fragment) and
   the bare `host:port` form, against a real desktop.
3. The reachability failure messages: wrong port, a web server that is not
   Beacon, Remote control turned off on the desktop.
4. Switching back and forth with music playing: the queue keeps advancing
   with the screen off while the remote screen is shown, and neither page
   reloads on return. This is the riskiest part - it rests on the server
   page staying `VISIBLE` behind the remote container.
5. The remote page reloading itself when it comes back to the foreground
   (it is the page's own business, but a page that does not reload its
   EventSource after a long background may look disconnected until Reload).
6. The bar's look at various densities and with the display cutout; the bar
   sits inside the same root inset padding as everything else, but nobody
   has looked at it on glass.
7. Back within the remote page on a path that actually has history (the hash
   router means `canGoBack()` usually cannot, so Back normally means "This
   phone" - which is the intended outcome, just worth confirming).
8. The `Control desktop` shortcut created by the launcher after a fresh
   install, and `onNewIntent` arriving while the app is already on the remote
   screen.
9. Pairing a second desktop: the first one's stored password really is
   gone (a browser's local storage is inspectable, `WebStorage.deleteOrigin`
   is not observable from here).

Two things I could not check at all from this host: whether
`play-services-code-scanner:16.1.0` passes Play Store policy for a sideloaded
app (it does, it is Google's own), and whether the scanner's dependency
pulls in a newer `play-services-*` than Media3 wants - the build resolves it
and lint is quiet, but nobody has run it.

## Open questions

- **Should the remote screen keep the phone playing louder?** Nothing here
  changes audio focus, so playback continues as before. If the user would
  rather the phone pause while steering the desktop, that is a decision for
  the next phase, not a bug.
- **The desktop's own Remote Control state is not surfaced.** The app stores
  only the base and lets the page show its own PIN screen for a stale
  password, as the brief says. A "the desktop is not answering" hint before
  opening (a cheap `/remote/state`-style probe) could be nicer, but it would
  duplicate what the error view already does.
- **`/remote` as an accepted path** is what the brief asks for and what a
  person might read off the screen; the remote app is only served under
  `/remote/app/`, and the base is normalised to that. If the desktop ever
  serves another path under `/remote/`, this parser would need to know.
- Phase 2 (Media3/notification control of the desktop, Android Auto, offline
  downloads) is untouched, as asked.

## Changed after review (1.14.11)

The native bar on the remote screen was dropped after the first real use: it
read as distracting chrome. Both pages' own logos are the switch instead - a
long-press swaps screens, a badge says which side is showing (the server page
calls `openDesktopRemote()`; the remote page gets a separate one-method
`BeaconAppSwitch` interface, `AppSwitchBridge.kt`). Pair again / Forget
desktop moved to a native dialog behind the More page's Control desktop row
menu (`desktopRemoteMenu()`); Reload went with the bar. Both top bars grew to
64px with a 48px logo target so the logo sits in the same place on each.

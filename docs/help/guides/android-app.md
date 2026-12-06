---
group: connecting
order: 4
---

# Beacon on Android

The Android app is Beacon's own web interface with a native player behind
it. It is for the case the browser cannot cover: music from the phone itself,
through Bluetooth headphones, with the screen off and the app in the
background. Casting and everything else are the same interface talking to the
same server.

## Installing

The APK is attached to a Beacon release on GitHub, named
`Beacon-<version>-android.apk`. Download it on the phone, allow the browser or
file manager to install unknown apps (Android Settings → Apps → Special app
access → Install unknown apps), then open the file.

On first start, enter the address you open Beacon at in a browser - for
example `http://192.168.1.10:7070`, a Tailscale address, or an `https://` one
- and press **Connect**. The app checks that the address really is a Beacon
server before it saves it. After that it opens your server's own interface, so
sign in there as usual.

The address is remembered. To change it, use **Change server** on the
load-error screen, or long-press the app icon and choose the **Change server**
shortcut.

## What it does

- **Plays on the phone itself, in the background.** Music keeps playing with
  the screen off, through headphones or a Bluetooth speaker, and the queue
  advances while the app is not on screen.
- **Shows the standard Android media notification and lock-screen controls.**
  Play, pause, previous, next and seeking go through Beacon's own playback
  logic, so radio groups step correctly and a live station reconnects rather
  than resuming a stale buffer. A station's current song and cover follow
  the music on the lock screen, with the screen off too.
- **Favorites from the notification.** The heart next to the controls adds
  the playing song to your favorites, or takes it out again - also from the
  lock screen. It is not shown for radio.
- **Uses the phone's media buttons and audio focus.** Headset and Bluetooth
  buttons work, a phone call pauses playback, and unplugging headphones pauses
  instead of playing out loud.
- **Casts like any other Beacon client.** Sonos, AirPlay, Chromecast and DLNA
  are still driven by the Beacon server, so the phone can start and control
  them and then be put away.

Because the app loads the server's own interface, an update you deploy to the
server reaches the app without a new APK; only a change to the native player
needs one. The app offers to reload when it notices a newer server version.
While music plays, swiping the app away does not close it, so to load the new
version at once, stop it in Android Settings → Apps → Beacon → **Force stop**
and open it again.

## Controlling Beacon on your computer

If you also run the Beacon app on your computer, this app can switch to that
computer's remote control and back - the phone keeps playing, and the
computer's playback is the one you are steering.

1. On the computer, open Beacon → **Settings** → **Remote control**.
2. On the phone, open **More** → **Control desktop**.
3. Scan the code shown on the computer, or copy the link under it and paste
   it into the phone.

The computer is remembered. After that, **long-press the Beacon logo** at the
top left to switch between your phone and the computer, either way round; a
small badge on the logo (a phone or a monitor) shows which one you are
looking at. Switching never interrupts playback. **Control desktop** in More,
the long-press shortcut on the app icon, and the back button work too.

**Pair again** and **Forget desktop** are in the menu (⋮) on the Control
desktop row in More; **Forget desktop** also clears the pairing saved on this
phone, so pair again to use it. The logo switch on the computer's side needs
Beacon 1.14.11 or later on the computer.

The desktop's remote control has to be switched on for this: Beacon can only
pair while **Remote control** is enabled on the computer.

## What it does not do yet

- No offline downloads and no Android Auto.
- No equalizer on the phone. Speakers keep their own equalizer when casting.
- No local gapless or crossfade: the phone behaves as if transitions are off.
  Casting still uses the server-side mix.
- No in-app update of the APK itself. Install a newer release over the old
  one, from the same signing key.

## Notes

The server address can be plain `http` on a home network or Tailscale. If it
is `https` with a certificate you issued yourself, install that certificate
on the phone first. The app only injects its player bridge into the
configured server's own pages; links to anywhere else open in your browser.

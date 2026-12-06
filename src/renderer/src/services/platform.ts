/** Whether this page is running inside the Android app rather than a
 * browser.
 *
 * The app injects `window.BeaconAndroid` only for the configured server's
 * own origin (see android/.../MainActivity.kt), so its presence is also the
 * capability signal: everything behind it is the native player, not the
 * WebView's own audio. Absent in Electron and in every browser. */
export function isAndroidApp(): boolean {
  return typeof window !== 'undefined' && typeof window.BeaconAndroid !== 'undefined'
}

/** Whether the app can switch to a paired desktop's remote-control page.
 *
 * A separate check from [isAndroidApp] because the server's UI is deployed
 * independently of the APK: a newer page reaches an older app that has no
 * such screens at all, and a row that does nothing is worse than no row. */
export function canControlDesktop(): boolean {
  return (
    typeof window !== 'undefined' && typeof window.BeaconAndroid?.openDesktopRemote === 'function'
  )
}

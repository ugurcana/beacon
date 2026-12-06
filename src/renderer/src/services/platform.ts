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

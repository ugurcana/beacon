/** Media buttons pressed in the Android notification, lock screen, on a
 * Bluetooth device or on a headset. The app's own playback store decides
 * what they mean - a radio group steps, a station reconnects, the queue
 * advances - so the native side hands them here instead of acting on them.
 */

export type AndroidRemoteAction =
  'play' | 'pause' | 'toggle' | 'next' | 'previous' | 'seek' | 'favorite'

export interface AndroidRemoteCommand {
  action: AndroidRemoteAction
  position?: number
}

let handler: ((command: AndroidRemoteCommand) => void) | null = null

export function setAndroidRemoteHandler(
  next: ((command: AndroidRemoteCommand) => void) | null,
): void {
  handler = next
}

export function dispatchAndroidRemote(command: AndroidRemoteCommand): void {
  handler?.(command)
}

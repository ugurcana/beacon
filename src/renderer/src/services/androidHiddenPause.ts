import type { App, ComponentPublicInstance, EffectScope } from 'vue'
import { isAndroidApp } from '@/services/platform'

/** Android app only: the views that look things up for the song on screen
 * stop reacting while the page is hidden, and catch up once on return.
 *
 * With the screen off the app's page still sees every song change, but its
 * requests are held until it is shown again. An hour away came back to ~17
 * songs' worth of waveforms, artist pictures and lyrics in one burst, and
 * the song actually playing waited 20-45 s behind them (measured
 * 2026-12-20, docs/investigations/phone-and-browser/
 * android-app-sluggish-after-screen-off.md).
 *
 * A paused effect scope (Vue 3.5) runs none of its watchers; on resume each
 * one that was triggered runs once, with the current value - only the song
 * playing now. Kept out of the views themselves, which upstream changes
 * often. A desktop window or a browser tab sends these requests as songs
 * play, so it needs none of this. */
const PAUSED_WHILE_HIDDEN = new Set(['NowPlayingView', 'SongWaveform'])

const listeners = new WeakMap<ComponentPublicInstance, () => void>()

export function installAndroidHiddenPause(app: App): void {
  if (!isAndroidApp()) return
  app.mixin({
    mounted(this: ComponentPublicInstance) {
      if (!PAUSED_WHILE_HIDDEN.has(this.$options.name ?? '')) return
      // Every component instance has one; Vue only leaves it out of the type.
      const { scope } = this.$ as unknown as { scope: EffectScope }
      const follow = () => {
        if (document.visibilityState === 'visible') scope.resume()
        else scope.pause()
      }
      listeners.set(this, follow)
      document.addEventListener('visibilitychange', follow)
      follow()
    },
    beforeUnmount(this: ComponentPublicInstance) {
      const follow = listeners.get(this)
      if (!follow) return
      document.removeEventListener('visibilitychange', follow)
      listeners.delete(this)
    },
  })
}

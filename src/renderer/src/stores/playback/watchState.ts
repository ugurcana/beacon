import { effectScope, watch, type WatchSource } from 'vue'

/** What `store.$subscribe(callback, { detached: true })` did, without its
 * deep walk of the whole state.
 *
 * $subscribe is a deep watch: every change re-reads every property of every
 * object in the state. The playback store holds the queue twice (queue and
 * originalQueue), and its position changes four times a second, so a
 * 1,227-song queue cost a phone ~80% of a core while playing, screen off,
 * with three such subscribers (measured 2026-12-19).
 *
 * Two levels are walked instead: the state's own fields, and the items of
 * its lists and objects (a queue's order and length, a station swapped),
 * not what is inside each song. A caller that shows a song's own fields
 * (the heart) names it in `alsoDeep`. */
export function onStateChange(
  store: { $state: object },
  callback: () => void,
  alsoDeep: WatchSource[] = [],
): () => void {
  // Detached: callers run from inside a component's created(), and a
  // watcher bound to it would stop with that component.
  const scope = effectScope(true)
  scope.run(() => {
    watch(() => store.$state, callback, { deep: 2 })
    if (alsoDeep.length) watch(alsoDeep, callback, { deep: true })
  })
  return () => scope.stop()
}

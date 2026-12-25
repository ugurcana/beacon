import { effectScope, watch } from 'vue'
import { useLibraryStore } from '@/stores/library'
import { usePlaybackStore } from '@/stores/playback'
import { plan } from '@/services/streamQuality'
import type { Song } from '@/types/library'

/** Android app only: tells the native player which songs come next, so it
 * can fetch them while there is a connection (android/.../SongPreloader.kt)
 * and a dead zone on the road is not heard. */

const SONGS_AHEAD = 3

/** The same URL startLocalSongDirectly() asks for when it starts `song`
 * from the top - the app recognises the song by it. Not localStreamUrl(),
 * which also records it as the stream that is playing. */
function streamUrl(song: Song): string {
  const store = usePlaybackStore()
  const { quality } = plan(song, store.localQuality)
  const url = useLibraryStore().client().streamUrl(song.id, quality)
  const full = quality.format === 'original' ? url : `${url}&start=0.000`
  return new URL(full, window.location.href).toString()
}

/** The next songs in play order. None for a station or a cast, whose audio
 * does not come through this player, or under repeat-one. */
export function songsToPreload(): Song[] {
  const { queue, currentIndex, repeatMode, radioStation, isCasting, preview } = usePlaybackStore()
  if (radioStation || isCasting || preview || repeatMode === 'one' || currentIndex < 0) return []
  const songs: Song[] = []
  for (let step = 1; step <= SONGS_AHEAD && step < queue.length; step++) {
    const index = currentIndex + step
    if (index >= queue.length && repeatMode !== 'all') break
    songs.push(queue[index % queue.length]!)
  }
  return songs
}

export function installAndroidPreload(): void {
  const bridge = window.BeaconAndroid
  // Apps built before it lack the method.
  if (typeof bridge?.preload !== 'function') return
  // The list as text, so the watcher only fires when it really changed.
  effectScope(true).run(() =>
    watch(
      () => JSON.stringify(songsToPreload().map(streamUrl)),
      (urls) => bridge.preload!(urls),
    ),
  )
}

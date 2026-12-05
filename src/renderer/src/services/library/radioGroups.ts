/** Radio groups: the pure part. A group is an ordered list of saved station
 * ids (see RadioGroup), so stepping through it is index arithmetic, not
 * playback state — that lives in the playback store. */
import type { RadioGroup, RadioStation } from '@/types/library'

function uniqueIds(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  const seen = new Set<string>()
  const ids: string[] = []
  for (const id of value) {
    if (typeof id !== 'string' || !id || seen.has(id)) continue
    seen.add(id)
    ids.push(id)
  }
  return ids
}

/** Whatever storage or another device left behind, cut down to the shape
 * this build understands. Ordered as it came, with duplicate ids dropped and
 * a last-played id only kept while it is still in the group. */
export function sanitizeRadioGroups(value: unknown): RadioGroup[] {
  if (!Array.isArray(value)) return []
  const seenGroups = new Set<string>()
  const groups: RadioGroup[] = []
  for (const raw of value) {
    if (!raw || typeof raw !== 'object') continue
    const entry = raw as Record<string, unknown>
    const id = typeof entry.id === 'string' ? entry.id.trim() : ''
    const name = typeof entry.name === 'string' ? entry.name.trim() : ''
    if (!id || !name || seenGroups.has(id)) continue
    const stationIds = uniqueIds(entry.stationIds)
    const last = typeof entry.lastStationId === 'string' ? entry.lastStationId : null
    seenGroups.add(id)
    groups.push({
      id,
      name,
      stationIds,
      lastStationId: last && stationIds.includes(last) ? last : null,
    })
  }
  return groups
}

/** The saved stations a group names, in the group's own order. Ids the
 * current station list no longer has are left out rather than producing a
 * hole for next/previous to land on. */
export function groupStations(group: RadioGroup, stations: RadioStation[]): RadioStation[] {
  const byId = new Map(stations.map((station) => [station.id, station]))
  return group.stationIds
    .map((id) => byId.get(id))
    .filter((station): station is RadioStation => station !== undefined)
}

/** Which station of `stationIds` comes `delta` steps from `currentId`,
 * wrapping at both ends. A group of one returns that station. `currentId`
 * null (or no longer in the group) starts at the first station going
 * forward and the last going backward. */
export function nextGroupStationId(
  stationIds: string[],
  currentId: string | null,
  delta: 1 | -1,
): string | null {
  if (stationIds.length === 0) return null
  const current = currentId ? stationIds.indexOf(currentId) : -1
  if (current === -1) return delta === 1 ? stationIds[0]! : stationIds[stationIds.length - 1]!
  return stationIds[(current + delta + stationIds.length) % stationIds.length]!
}

/** Where playing a group should begin: the station it was last played from
 * while that one is still in it, otherwise the first. */
export function groupStartStationId(group: RadioGroup): string | null {
  if (group.lastStationId && group.stationIds.includes(group.lastStationId)) {
    return group.lastStationId
  }
  return group.stationIds[0] ?? null
}

/** The group's station ids with `stationId` removed, for the one action that
 * has to forget a deleted station. Returns the same array when it was not in
 * the group, so callers can skip a write. */
export function withoutStation(stationIds: string[], stationId: string): string[] {
  return stationIds.includes(stationId) ? stationIds.filter((id) => id !== stationId) : stationIds
}

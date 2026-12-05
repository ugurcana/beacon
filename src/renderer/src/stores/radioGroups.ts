import { defineStore } from 'pinia'
import { accountScopedKey } from '@/services/accountKey'
import { pushAccountSettings } from '@/services/connect/accountSettings'
import { sanitizeRadioGroups, withoutStation } from '@/services/library/radioGroups'
import type { RadioGroup } from '@/types/library'

const GROUPS_KEY = 'beacon.radio-groups'

// Same shape as the other account-scoped lists: the local copy is what this
// device can read before (or without) connect, and the account sync carries
// the same list to the next one. Which account it belongs to is the storage
// key's and, remotely, account_settings.py's identity — see
// services/accountKey.ts.
function loadGroups(): RadioGroup[] {
  try {
    const raw = localStorage.getItem(accountScopedKey(GROUPS_KEY))
    return raw ? sanitizeRadioGroups(JSON.parse(raw)) : []
  } catch {
    return []
  }
}

function saveLocal(groups: RadioGroup[]): void {
  try {
    localStorage.setItem(accountScopedKey(GROUPS_KEY), JSON.stringify(groups))
  } catch {
    // Non-critical — worst case a group change doesn't survive the next
    // launch. The in-memory copy stays as it is.
  }
}

function newGroupId(): string {
  return `radio-group-${Math.random().toString(36).slice(2, 10)}`
}

export const useRadioGroupsStore = defineStore('radioGroups', {
  state: () => ({
    groups: loadGroups(),
  }),
  getters: {
    byId(state): (id: string) => RadioGroup | null {
      return (id) => state.groups.find((group) => group.id === id) ?? null
    },
  },
  actions: {
    /** Local write plus the account sync, the pair every change below is.
     * Sends the whole ordered list: a group's order is part of its value,
     * so there is no smaller patch that says the same thing. */
    commit(): void {
      saveLocal(this.groups)
      void pushAccountSettings({ radioGroups: this.groups }).catch(() => {})
    },

    create(name: string): RadioGroup | null {
      const trimmed = name.trim()
      if (!trimmed) return null
      const group: RadioGroup = {
        id: newGroupId(),
        name: trimmed,
        stationIds: [],
        lastStationId: null,
      }
      this.groups = [...this.groups, group]
      this.commit()
      return group
    },

    rename(id: string, name: string): void {
      const trimmed = name.trim()
      if (!trimmed) return
      this.groups = this.groups.map((group) =>
        group.id === id ? { ...group, name: trimmed } : group,
      )
      this.commit()
    },

    remove(id: string): void {
      const remaining = this.groups.filter((group) => group.id !== id)
      if (remaining.length === this.groups.length) return
      this.groups = remaining
      this.commit()
    },

    /** Replaces a group's stations wholesale, which is what the edit dialog
     * saves. Duplicates are dropped; `lastStationId` only survives while its
     * station does. */
    setStations(id: string, stationIds: string[]): void {
      const unique = [...new Set(stationIds.filter(Boolean))]
      this.groups = this.groups.map((group) => {
        if (group.id !== id) return group
        const lastStationId =
          group.lastStationId && unique.includes(group.lastStationId) ? group.lastStationId : null
        return { ...group, stationIds: unique, lastStationId }
      })
      this.commit()
    },

    addStation(id: string, stationId: string): void {
      const group = this.byId(id)
      if (!group || group.stationIds.includes(stationId)) return
      this.setStations(id, [...group.stationIds, stationId])
    },

    removeStationFromGroup(id: string, stationId: string): void {
      const group = this.byId(id)
      if (!group) return
      this.setStations(
        id,
        group.stationIds.filter((station) => station !== stationId),
      )
    },

    /** Moves one station one place up or down within its group. */
    moveStation(id: string, stationId: string, delta: 1 | -1): void {
      const group = this.byId(id)
      if (!group) return
      const index = group.stationIds.indexOf(stationId)
      const target = index + delta
      if (index < 0 || target < 0 || target >= group.stationIds.length) return
      const stationIds = [...group.stationIds]
      ;[stationIds[index], stationIds[target]] = [stationIds[target]!, stationIds[index]!]
      this.setStations(id, stationIds)
    },

    /** Remembers where a group was left off, so playing it again starts on
     * the station that was heard rather than always at the top. */
    rememberPlayed(id: string, stationId: string): void {
      const group = this.byId(id)
      if (!group || !group.stationIds.includes(stationId)) return
      if (group.lastStationId === stationId) return
      this.groups = this.groups.map((entry) =>
        entry.id === id ? { ...entry, lastStationId: stationId } : entry,
      )
      this.commit()
    },

    /** Deleting a saved station takes it out of every group. The group
     * itself stays, even when that leaves it empty — it is the listener's
     * named grouping, not a station list that owns it. */
    forgetStation(stationId: string): void {
      let changed = false
      const groups = this.groups.map((group) => {
        const stationIds = withoutStation(group.stationIds, stationId)
        if (stationIds === group.stationIds) return group
        changed = true
        return {
          ...group,
          stationIds,
          lastStationId: group.lastStationId === stationId ? null : group.lastStationId,
        }
      })
      if (!changed) return
      this.groups = groups
      this.commit()
    },

    /** A value pulled off the account sync. Applied without pushing it
     * straight back — it is already the server's — but written locally so
     * the next launch has it before connect answers. */
    adopt(value: unknown): void {
      this.groups = sanitizeRadioGroups(value)
      saveLocal(this.groups)
    },

    /** Re-reads this account's own stored list. state() only runs once, at
     * app boot, before login has resolved who is signed in; wired up from
     * services/accountScopedStores.ts. */
    reloadForAccount(): void {
      this.groups = loadGroups()
    },
  },
})

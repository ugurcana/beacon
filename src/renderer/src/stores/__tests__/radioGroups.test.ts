import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useRadioGroupsStore } from '../radioGroups'
import { pushAccountSettings } from '@/services/connect/accountSettings'

vi.mock('@/services/connect/accountSettings', () => ({
  pushAccountSettings: vi.fn().mockResolvedValue({}),
}))

describe('radioGroups store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    vi.mocked(pushAccountSettings).mockClear()
  })

  it('creates a named, empty group and syncs it', () => {
    const store = useRadioGroupsStore()

    const group = store.create('  Discovery  ')

    expect(group).toMatchObject({
      name: 'Discovery',
      stationIds: [],
      lastStationId: null,
    })
    expect(store.groups).toEqual([group])
    expect(pushAccountSettings).toHaveBeenCalledWith({ radioGroups: store.groups })
  })

  it('ignores a blank name', () => {
    const store = useRadioGroupsStore()

    expect(store.create('   ')).toBeNull()
    expect(store.groups).toEqual([])
    expect(pushAccountSettings).not.toHaveBeenCalled()
  })

  it('renames, removes, and adds stations in order', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Mood')!

    store.rename(group.id, 'Evening')
    store.addStation(group.id, 'a')
    store.addStation(group.id, 'b')
    store.addStation(group.id, 'a') // already there

    expect(store.byId(group.id)).toMatchObject({
      name: 'Evening',
      stationIds: ['a', 'b'],
    })

    store.remove(group.id)
    expect(store.groups).toEqual([])
  })

  it('moves a station one place in either direction', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Mood')!
    store.setStations(group.id, ['a', 'b', 'c'])

    store.moveStation(group.id, 'b', -1)
    expect(store.byId(group.id)?.stationIds).toEqual(['b', 'a', 'c'])

    store.moveStation(group.id, 'b', 1)
    expect(store.byId(group.id)?.stationIds).toEqual(['a', 'b', 'c'])
  })

  it('does not move a station past either end', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Mood')!
    store.setStations(group.id, ['a', 'b'])

    store.moveStation(group.id, 'a', -1)
    store.moveStation(group.id, 'b', 1)

    expect(store.byId(group.id)?.stationIds).toEqual(['a', 'b'])
  })

  it('remembers the last station played, and forgets one that leaves', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Mood')!
    store.setStations(group.id, ['a', 'b'])

    store.rememberPlayed(group.id, 'b')
    expect(store.byId(group.id)?.lastStationId).toBe('b')

    store.setStations(group.id, ['a'])
    expect(store.byId(group.id)?.lastStationId).toBeNull()
  })

  it('takes a deleted station out of every group but keeps the group', () => {
    const store = useRadioGroupsStore()
    const first = store.create('Discovery')!
    const second = store.create('Jazz')!
    store.setStations(first.id, ['a', 'b'])
    store.setStations(second.id, ['b'])
    store.rememberPlayed(first.id, 'b')

    store.forgetStation('b')

    expect(store.byId(first.id)).toMatchObject({
      stationIds: ['a'],
      lastStationId: null,
    })
    // Empty, not removed: the name the listener gave this grouping is still
    // theirs, and the group can be filled again.
    expect(store.byId(second.id)).toMatchObject({ stationIds: [], lastStationId: null })
    expect(store.groups).toHaveLength(2)
  })

  it('adopts a remote value without pushing it back', () => {
    const store = useRadioGroupsStore()

    store.adopt([
      { id: 'remote', name: 'From another device', stationIds: ['x', 'x'], lastStationId: 'x' },
    ])

    expect(store.groups).toEqual([
      { id: 'remote', name: 'From another device', stationIds: ['x'], lastStationId: 'x' },
    ])
    expect(pushAccountSettings).not.toHaveBeenCalled()
  })

  it('round-trips through local storage into a fresh store', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Discovery')!
    store.setStations(group.id, ['fip', 'fip-pop'])
    store.rememberPlayed(group.id, 'fip-pop')

    // A fresh Pinia and store instance, as after a reload: state() reads the
    // local copy this account already has.
    setActivePinia(createPinia())
    const restored = useRadioGroupsStore()

    expect(restored.groups).toEqual([
      {
        id: group.id,
        name: 'Discovery',
        stationIds: ['fip', 'fip-pop'],
        lastStationId: 'fip-pop',
      },
    ])
  })

  it('the pushed list is what another device adopts', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Jazz')!
    store.setStations(group.id, ['a', 'b'])
    store.rememberPlayed(group.id, 'b')
    const pushed = vi.mocked(pushAccountSettings).mock.lastCall?.[0]

    setActivePinia(createPinia())
    const otherDevice = useRadioGroupsStore()
    otherDevice.adopt(pushed?.radioGroups)

    expect(otherDevice.groups).toEqual(store.groups)
  })

  it('reloadForAccount re-reads what this account has stored', () => {
    const store = useRadioGroupsStore()
    store.create('Discovery')

    store.groups = []
    store.reloadForAccount()

    expect(store.groups.map((group) => group.name)).toEqual(['Discovery'])
  })
})

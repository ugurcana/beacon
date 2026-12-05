import { describe, expect, it } from 'vitest'
import {
  groupStartStationId,
  groupStations,
  nextGroupStationId,
  sanitizeRadioGroups,
  withoutStation,
} from '../radioGroups'
import type { RadioGroup, RadioStation } from '@/types/library'

function station(id: string, name = id): RadioStation {
  return { id, name, streamUrl: `https://stream.example/${id}`, homePageUrl: null }
}

function group(stationIds: string[], lastStationId: string | null = null): RadioGroup {
  return { id: 'g1', name: 'Mood', stationIds, lastStationId }
}

describe('nextGroupStationId', () => {
  const ids = ['a', 'b', 'c']

  it('steps forward through the list', () => {
    expect(nextGroupStationId(ids, 'a', 1)).toBe('b')
    expect(nextGroupStationId(ids, 'b', 1)).toBe('c')
  })

  it('wraps from the last station round to the first', () => {
    expect(nextGroupStationId(ids, 'c', 1)).toBe('a')
  })

  it('steps backward through the list', () => {
    expect(nextGroupStationId(ids, 'c', -1)).toBe('b')
    expect(nextGroupStationId(ids, 'b', -1)).toBe('a')
  })

  it('wraps from the first station round to the last', () => {
    expect(nextGroupStationId(ids, 'a', -1)).toBe('c')
  })

  it('a group of one comes back to itself in both directions', () => {
    expect(nextGroupStationId(['only'], 'only', 1)).toBe('only')
    expect(nextGroupStationId(['only'], 'only', -1)).toBe('only')
  })

  it('starts at the first going forward and the last going backward when there is no current station', () => {
    expect(nextGroupStationId(ids, null, 1)).toBe('a')
    expect(nextGroupStationId(ids, null, -1)).toBe('c')
  })

  it('does the same when the current station is no longer in the group', () => {
    expect(nextGroupStationId(ids, 'gone', 1)).toBe('a')
    expect(nextGroupStationId(ids, 'gone', -1)).toBe('c')
  })

  it('has nowhere to go in an empty group', () => {
    expect(nextGroupStationId([], null, 1)).toBeNull()
  })
})

describe('groupStartStationId', () => {
  it('starts from the last station played, when it is still in the group', () => {
    expect(groupStartStationId(group(['a', 'b', 'c'], 'b'))).toBe('b')
  })

  it('starts from the first station when nothing was played yet', () => {
    expect(groupStartStationId(group(['a', 'b']))).toBe('a')
  })

  it('ignores a last station that has left the group', () => {
    expect(groupStartStationId(group(['a', 'b'], 'gone'))).toBe('a')
  })

  it('has nothing to start in an empty group', () => {
    expect(groupStartStationId(group([]))).toBeNull()
  })
})

describe('groupStations', () => {
  it('resolves the saved stations in the group’s own order', () => {
    const stations = [station('a'), station('b'), station('c')]
    expect(groupStations(group(['c', 'a']), stations).map((entry) => entry.id)).toEqual(['c', 'a'])
  })

  it('leaves out ids the saved list no longer has', () => {
    const stations = [station('a'), station('c')]
    expect(groupStations(group(['a', 'gone', 'c']), stations).map((entry) => entry.id)).toEqual([
      'a',
      'c',
    ])
  })
})

describe('sanitizeRadioGroups', () => {
  it('keeps valid groups in order, trimming names and dropping duplicates', () => {
    const value = [
      { id: 'g1', name: '  Discovery  ', stationIds: ['a', 'b'], lastStationId: 'b' },
      { id: 'g1', name: 'Duplicate id', stationIds: ['c'] },
      { id: 'g2', name: 'Jazz', stationIds: ['c', 'c', 'd'], lastStationId: 'gone' },
    ]
    expect(sanitizeRadioGroups(value)).toEqual([
      { id: 'g1', name: 'Discovery', stationIds: ['a', 'b'], lastStationId: 'b' },
      { id: 'g2', name: 'Jazz', stationIds: ['c', 'd'], lastStationId: null },
    ])
  })

  it('drops anything that is not a group with a name and id', () => {
    expect(
      sanitizeRadioGroups([
        null,
        'nope',
        { id: '', name: 'No id' },
        { id: 'g', name: '   ' },
        { id: 'ok', name: 'Kept', stationIds: 'not-a-list' },
      ]),
    ).toEqual([{ id: 'ok', name: 'Kept', stationIds: [], lastStationId: null }])
  })

  it('returns an empty list for a value that is not a list at all', () => {
    expect(sanitizeRadioGroups({ id: 'g', name: 'Not a list' })).toEqual([])
    expect(sanitizeRadioGroups(null)).toEqual([])
  })
})

describe('withoutStation', () => {
  it('removes the station from the order', () => {
    expect(withoutStation(['a', 'b', 'c'], 'b')).toEqual(['a', 'c'])
  })

  it('returns the same array when the station was not there', () => {
    const ids = ['a', 'b']
    expect(withoutStation(ids, 'gone')).toBe(ids)
  })
})

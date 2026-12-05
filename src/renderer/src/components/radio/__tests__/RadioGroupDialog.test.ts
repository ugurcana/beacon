import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createVuetify } from 'vuetify'
import * as components from 'vuetify/components'
import * as directives from 'vuetify/directives'
import { i18n } from '@/i18n'
import { useLibraryStore } from '@/stores/library'
import { useRadioGroupsStore } from '@/stores/radioGroups'
import RadioGroupDialog from '../RadioGroupDialog.vue'
import type { RadioGroup, RadioStation } from '@/types/library'

vi.mock('@/services/connect/accountSettings', () => ({
  pushAccountSettings: vi.fn().mockResolvedValue({}),
}))

const vuetify = createVuetify({ components, directives })

interface DialogInstance {
  name: string
  stationIds: string[]
  selected: RadioStation[]
  available: RadioStation[]
  open(group: RadioGroup | null): void
  addStation(id: unknown): void
  removeStation(id: string): void
  moveStation(id: string, delta: 1 | -1): void
  save(): void
}

function makeStation(id: string, name: string): RadioStation {
  return { id, name, streamUrl: `https://stream.example/${id}`, homePageUrl: null }
}

function mountDialog(): ReturnType<typeof mount> {
  return mount(RadioGroupDialog, {
    global: { plugins: [vuetify, i18n], stubs: { CoverArt: true } },
    attachTo: document.body,
  })
}

function instance(wrapper: ReturnType<typeof mount>): DialogInstance {
  return wrapper.vm as unknown as DialogInstance
}

describe('RadioGroupDialog', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    useLibraryStore().radioStations = [
      makeStation('a', 'FIP'),
      makeStation('b', 'Radio Paradise'),
      makeStation('c', 'KEXP'),
    ]
    document.body.innerHTML = ''
  })

  it('creates a group with the stations added and moved in the dialog', () => {
    const wrapper = mountDialog()
    const dialog = instance(wrapper)

    dialog.open(null)
    dialog.name = 'Discovery'
    dialog.addStation('b')
    dialog.addStation('a')
    // a is after b until it is moved up.
    dialog.moveStation('a', -1)
    dialog.save()

    expect(useRadioGroupsStore().groups).toMatchObject([
      { name: 'Discovery', stationIds: ['a', 'b'] },
    ])
    expect(wrapper.emitted('saved')).toHaveLength(1)
  })

  it('edits an existing group without offering its own stations again', () => {
    const store = useRadioGroupsStore()
    const group = store.create('Mood')!
    store.setStations(group.id, ['a', 'b'])
    const wrapper = mountDialog()
    const dialog = instance(wrapper)

    dialog.open({ ...group, stationIds: ['a', 'b'] })

    expect(dialog.available.map((station) => station.id)).toEqual(['c'])
    expect(dialog.selected.map((station) => station.id)).toEqual(['a', 'b'])

    dialog.name = 'Evening'
    dialog.removeStation('a')
    dialog.save()

    expect(useRadioGroupsStore().byId(group.id)).toMatchObject({
      name: 'Evening',
      stationIds: ['b'],
    })
  })

  it('does not save a group with no name', () => {
    const wrapper = mountDialog()
    const dialog = instance(wrapper)

    dialog.open(null)
    dialog.name = '   '
    dialog.save()

    expect(useRadioGroupsStore().groups).toEqual([])
    expect(wrapper.emitted('saved')).toBeUndefined()
  })
})

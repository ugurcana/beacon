import { beforeEach, describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createVuetify } from 'vuetify'
import * as components from 'vuetify/components'
import * as directives from 'vuetify/directives'
import { i18n } from '@/i18n'
import { useLibraryStore } from '@/stores/library'
import { usePlaybackStore } from '@/stores/playback'
import RadioGroupCard from '../RadioGroupCard.vue'
import type { RadioGroup, RadioStation } from '@/types/library'

const vuetify = createVuetify({ components, directives })

function makeStation(id: string, name: string): RadioStation {
  return { id, name, streamUrl: `https://stream.example/${id}`, homePageUrl: null }
}

function makeGroup(overrides: Partial<RadioGroup> = {}): RadioGroup {
  return {
    id: 'g1',
    name: 'Discovery',
    stationIds: ['a', 'b'],
    lastStationId: null,
    ...overrides,
  }
}

function mountCard(group = makeGroup()) {
  return mount(RadioGroupCard, {
    props: { group },
    global: { plugins: [vuetify, i18n], stubs: { CoverArt: true } },
  })
}

describe('RadioGroupCard', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    useLibraryStore().radioStations = [makeStation('a', 'FIP'), makeStation('b', 'Radio Paradise')]
  })

  it('plays the group from its play button', async () => {
    const wrapper = mountCard()

    await wrapper.get('.radio-group-card__actions button').trigger('click')

    expect(wrapper.emitted('play')?.[0]?.[0]).toMatchObject({ id: 'g1' })
  })

  it('emits edit and delete from their own buttons', async () => {
    const wrapper = mountCard()

    await wrapper.get(`[aria-label="${i18n.global.t('common.edit')}"]`).trigger('click')
    await wrapper.get(`[aria-label="${i18n.global.t('common.delete')}"]`).trigger('click')

    expect(wrapper.emitted('edit')?.[0]?.[0]).toMatchObject({ id: 'g1' })
    expect(wrapper.emitted('delete')?.[0]?.[0]).toMatchObject({ id: 'g1' })
  })

  it('offers no play action for a group whose stations have all gone', async () => {
    const wrapper = mountCard(makeGroup({ stationIds: ['gone'] }))

    const play = wrapper.get('.radio-group-card__actions button')
    expect(play.attributes('disabled')).toBeDefined()

    await play.trigger('click')
    expect(wrapper.emitted('play')).toBeUndefined()
  })

  it('marks the group that is playing', () => {
    usePlaybackStore().radioGroup = makeGroup()
    usePlaybackStore().isPlaying = true
    const wrapper = mountCard()

    expect(wrapper.classes()).toContain('radio-group-card--current')
  })
})

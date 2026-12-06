import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createVuetify } from 'vuetify'
import * as components from 'vuetify/components'
import * as directives from 'vuetify/directives'
import { i18n } from '@/i18n'
import { selectedLibraryId } from '@/services/libraryFilter'
import { useLibraryStore } from '@/stores/library'
import LibrarySwitch from '../LibrarySwitch.vue'

const vuetify = createVuetify({ components, directives })

function mountSwitch(folders: { id: string; name: string }[]) {
  const library = useLibraryStore()
  vi.spyOn(library, 'fetchMusicFolders').mockResolvedValue()
  library.musicFolders = folders
  return mount(LibrarySwitch, { global: { plugins: [vuetify, i18n] } })
}

describe('LibrarySwitch', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    selectedLibraryId.value = null
  })

  it('is not there on a server with a single library', () => {
    const wrapper = mountSwitch([{ id: '1', name: 'Music' }])

    expect(wrapper.find('.v-list-item').exists()).toBe(false)
  })

  it('names the library that is showing', async () => {
    selectedLibraryId.value = '2'
    const wrapper = mountSwitch([
      { id: '1', name: 'Music' },
      { id: '2', name: 'Audiobooks' },
    ])
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.v-list-item').attributes('aria-label')).toContain('Audiobooks')
  })

  it('says all libraries when none is picked', async () => {
    const wrapper = mountSwitch([
      { id: '1', name: 'Music' },
      { id: '2', name: 'Audiobooks' },
    ])
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.v-list-item').attributes('aria-label')).toContain('All libraries')
  })
})

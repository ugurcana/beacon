import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createVuetify } from 'vuetify'
import * as components from 'vuetify/components'
import * as directives from 'vuetify/directives'
import { i18n } from '@/i18n'
import { selectedLibraryId } from '@/services/libraryFilter'
import { useLibraryStore } from '@/stores/library'
import { useAuthStore } from '@/stores/auth'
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

  // The desktop layout mounts with the last run's server and user already
  // known but nobody signed in yet; asking then failed, read as "no
  // libraries", and the switch never appeared.
  it('asks for the libraries once signed in, not before', async () => {
    const auth = useAuthStore()
    auth.serverUrl = 'http://navidrome'
    auth.username = 'alice'
    const wrapper = mountSwitch([])
    const library = useLibraryStore()
    expect(library.fetchMusicFolders).not.toHaveBeenCalled()

    auth.authenticated = true
    await wrapper.vm.$nextTick()

    expect(library.fetchMusicFolders).toHaveBeenCalledOnce()
  })
})

<template>
  <!-- Nothing to switch between on a server with one library, which is
     - most of them - so nothing is shown there at all. -->
  <v-menu v-if="folders.length > 1" location="end" :offset="8">
    <template #activator="{ props: activator }">
      <!-- Tinted while one library is picked: a shorter album list with
         - nothing on screen saying why reads as albums gone missing. -->
      <v-list-item
        v-bind="activator"
        prepend-icon="mdi-bookshelf"
        :base-color="filtered ? 'primary' : undefined"
        :title="row ? $t('nav.library') : selectedName"
        :subtitle="row ? selectedName : undefined"
        :append-icon="row ? 'mdi-chevron-right' : undefined"
        :aria-label="`${$t('nav.library')}: ${selectedName}`"
      />
    </template>
    <v-list density="compact" class="library-switch__menu">
      <v-list-item
        v-for="option in options"
        :key="option.id ?? 'all'"
        :title="option.name"
        :active="option.id === selectedId"
        @click="choose(option.id)"
      >
        <template #append>
          <v-icon v-if="option.id === selectedId" icon="mdi-check" size="small" />
        </template>
      </v-list-item>
    </v-list>
  </v-menu>
</template>

<script lang="ts">
// Which of the server's libraries the app shows - see
// services/libraryFilter.ts for what a selection changes, and
// useLibraryStore().switchLibrary() for the switch itself.
import { selectedLibraryId } from '@/services/libraryFilter'
import { getAccountKey } from '@/services/accountKey'
import { useAuthStore } from '@/stores/auth'
import { useLibraryStore } from '@/stores/library'

export default {
  name: 'LibrarySwitch',
  props: {
    /** The phone's More page: a row reading "Library", the selection
     * underneath. The rail shows the selection as its label instead. */
    row: { type: Boolean, default: false },
  },
  computed: {
    libraryStore() {
      return useLibraryStore()
    },
    folders() {
      return this.libraryStore.musicFolders
    },
    selectedId(): string | null {
      return selectedLibraryId.value
    },
    filtered(): boolean {
      return this.selectedId !== null
    },
    options(): { id: string | null; name: string }[] {
      return [{ id: null, name: this.$t('nav.allLibraries') }, ...this.folders]
    },
    selectedName(): string {
      return this.options.find((option) => option.id === this.selectedId)?.name ?? ''
    },
    /** Each account has its own server and its own selection. Null until
     * the session is signed in: the server and user are known from the
     * last run before that, and a request then fails - which read as
     * "no libraries" and hid the switch for good on the desktop layout,
     * mounted that early. */
    signedInAccount(): string | null {
      return useAuthStore().authenticated ? getAccountKey() : null
    },
  },
  watch: {
    signedInAccount: {
      immediate: true,
      handler(account: string | null) {
        if (account) void this.libraryStore.fetchMusicFolders().catch(() => {})
      },
    },
  },
  methods: {
    choose(id: string | null) {
      void this.libraryStore.switchLibrary(id)
    },
  },
}
</script>

<style scoped>
.library-switch__menu {
  min-width: 200px;
}
</style>

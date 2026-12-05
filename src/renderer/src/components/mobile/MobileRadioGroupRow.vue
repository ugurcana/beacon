<template>
  <div
    class="radio-group-row mobile-row"
    :class="{ 'radio-group-row--current': isCurrent, 'radio-group-row--empty': !playable }"
    @click="playable && $emit('play', group)"
  >
    <cover-art
      v-if="firstStation"
      :radio-favicon="faviconFor(firstStation)"
      :size="MOBILE_ROW_ART_SIZE"
      rounded
      fallback-icon="mdi-radio"
      class="mobile-row__art"
    />
    <div v-else class="mobile-row__art radio-group-row__icon">
      <v-icon icon="mdi-playlist-music" size="24" />
    </div>

    <div class="mobile-row__text">
      <div class="text-body-medium" :class="{ 'text-primary': isCurrent }">
        {{ group.name }}
      </div>
      <div class="text-body-small text-medium-emphasis">
        {{ $n(stations.length) }}
        {{ stations.length === 1 ? $t('radio.groupStation1') : $t('radio.groupStationsN') }}
      </div>
    </div>

    <v-btn
      icon="mdi-dots-vertical"
      variant="text"
      density="comfortable"
      size="small"
      class="radio-group-row__menu"
      :title="$t('common.moreActions')"
      :aria-label="$t('common.moreActions')"
      @click.stop="openMenu($event)"
    />

    <tile-context-menu ref="menu">
      <v-list-item @click="$emit('edit', group)">
        <template #prepend><v-icon icon="mdi-pencil-outline" size="small" /></template>
        <v-list-item-title>{{ $t('common.edit') }}</v-list-item-title>
      </v-list-item>
      <v-list-item @click="$emit('delete', group)">
        <template #prepend><v-icon icon="mdi-delete-outline" size="small" /></template>
        <v-list-item-title>{{ $t('common.delete') }}</v-list-item-title>
      </v-list-item>
    </tile-context-menu>
  </div>
</template>

<script lang="ts">
import type { PropType } from 'vue'
import CoverArt from '@/components/library/CoverArt.vue'
import TileContextMenu from '@/components/library/TileContextMenu.vue'
import { MOBILE_ROW_ART_SIZE } from './rowMetrics'
import { useLibraryStore } from '@/stores/library'
import { usePlaybackStore } from '@/stores/playback'
import { groupStations } from '@/services/library/radioGroups'
import { radioFaviconRequest, type RadioFaviconRequest } from '@/services/connect/radio'
import type { RadioGroup, RadioStation } from '@/types/library'

export default {
  name: 'MobileRadioGroupRow',
  components: { CoverArt, TileContextMenu },
  props: {
    group: {
      type: Object as PropType<RadioGroup>,
      required: true,
    },
  },
  emits: ['play', 'edit', 'delete'],
  data() {
    return { MOBILE_ROW_ART_SIZE }
  },
  computed: {
    playbackStore() {
      return usePlaybackStore()
    },
    stations(): RadioStation[] {
      return groupStations(this.group, useLibraryStore().radioStations)
    },
    firstStation(): RadioStation | null {
      return this.stations[0] ?? null
    },
    playable(): boolean {
      return this.stations.length > 0
    },
    isCurrent(): boolean {
      return this.playbackStore.radioGroup?.id === this.group.id
    },
  },
  methods: {
    faviconFor(station: RadioStation): RadioFaviconRequest | null {
      if (!station.homePageUrl && !station.favicon) return null
      return radioFaviconRequest(station.homePageUrl ?? '', 48, station.favicon ?? '')
    },
    openMenu(event: MouseEvent) {
      const menu = this.$refs.menu as { open: (event: MouseEvent) => void } | undefined
      menu?.open(event)
    },
  },
}
</script>

<style scoped>
.radio-group-row {
  cursor: pointer;
}

.radio-group-row:hover,
.radio-group-row:active {
  background: var(--beacon-hover);
}

.radio-group-row--current {
  background: rgba(var(--v-theme-primary), 0.06);
}

/* An empty group is still a row to edit, but not one to tap for playback. */
.radio-group-row--empty {
  cursor: default;
}

.radio-group-row__icon {
  display: grid;
  place-items: center;
  border-radius: 4px;
  color: rgba(var(--v-theme-on-surface), 0.45);
  background: rgb(var(--v-theme-surface-bright));
}

.radio-group-row__menu {
  flex-shrink: 0;
}
</style>

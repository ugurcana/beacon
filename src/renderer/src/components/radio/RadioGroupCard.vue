<template>
  <div class="radio-group-card" :class="{ 'radio-group-card--current': isCurrent }">
    <!-- The first few stations' own logos, so a group reads as the stations
     - in it rather than as one more row with a generic icon. CoverArt is the
     - same component the station rows and cards use, batching included. -->
    <div class="radio-group-card__art">
      <cover-art
        v-for="station in previewStations"
        :key="station.id"
        :radio-favicon="faviconFor(station)"
        :size="44"
        rounded
        fallback-icon="mdi-radio"
        class="radio-group-card__logo"
      />
      <div v-if="!previewStations.length" class="radio-group-card__empty">
        <v-icon icon="mdi-playlist-music" size="24" />
      </div>
    </div>

    <div class="radio-group-card__info">
      <div class="radio-group-card__name">
        <span v-if="onAir" class="radio-group-card__bars" aria-hidden="true"><i /><i /><i /></span>
        <span class="radio-group-card__clip">{{ group.name }}</span>
      </div>
      <div class="text-body-small text-medium-emphasis">
        {{ $n(stations.length) }}
        {{ stations.length === 1 ? $t('radio.groupStation1') : $t('radio.groupStationsN') }}
      </div>
      <div class="text-body-small radio-group-card__stations">{{ stationNames || '\u00a0' }}</div>
    </div>

    <div class="radio-group-card__actions">
      <v-btn
        v-if="playable"
        color="primary"
        variant="flat"
        :prepend-icon="onAir ? 'mdi-stop' : 'mdi-play'"
        @click="$emit('play', group)"
      >
        {{ onAir ? $t('radio.stop') : $t('radio.groupPlay') }}
      </v-btn>
      <v-btn v-else variant="flat" disabled>{{ $t('radio.groupPlay') }}</v-btn>
      <v-btn
        icon="mdi-pencil-outline"
        variant="text"
        density="comfortable"
        :title="$t('common.edit')"
        :aria-label="$t('common.edit')"
        @click="$emit('edit', group)"
      />
      <v-btn
        icon="mdi-delete-outline"
        variant="text"
        density="comfortable"
        :title="$t('common.delete')"
        :aria-label="$t('common.delete')"
        @click="$emit('delete', group)"
      />
    </div>
  </div>
</template>

<script lang="ts">
import type { PropType } from 'vue'
import CoverArt from '@/components/library/CoverArt.vue'
import { useLibraryStore } from '@/stores/library'
import { usePlaybackStore } from '@/stores/playback'
import { groupStations } from '@/services/library/radioGroups'
import { radioFaviconRequest, type RadioFaviconRequest } from '@/services/connect/radio'
import type { RadioGroup, RadioStation } from '@/types/library'

const PREVIEW_LOGOS = 3

export default {
  name: 'RadioGroupCard',
  components: { CoverArt },
  props: {
    group: {
      type: Object as PropType<RadioGroup>,
      required: true,
    },
  },
  emits: ['play', 'edit', 'delete'],
  computed: {
    playbackStore() {
      return usePlaybackStore()
    },
    /** Resolved against the saved list, not the stored ids: a station that
     * has gone from the server stops counting here too. */
    stations(): RadioStation[] {
      return groupStations(this.group, useLibraryStore().radioStations)
    },
    previewStations(): RadioStation[] {
      return this.stations.slice(0, PREVIEW_LOGOS)
    },
    stationNames(): string {
      return this.stations.map((station) => station.name).join(' · ')
    },
    playable(): boolean {
      return this.stations.length > 0
    },
    isCurrent(): boolean {
      return this.playbackStore.radioGroup?.id === this.group.id
    },
    onAir(): boolean {
      return this.isCurrent && this.playbackStore.isPlaying
    },
  },
  methods: {
    faviconFor(station: RadioStation): RadioFaviconRequest | null {
      if (!station.homePageUrl && !station.favicon) return null
      return radioFaviconRequest(station.homePageUrl ?? '', 64, station.favicon ?? '')
    },
  },
}
</script>

<style scoped>
/* PlaylistCard's row geometry, for the same reason: a group is a line in a
 * flush panel, separated by hairlines and not by its own card. */
.radio-group-card {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 14px 20px 14px 14px;
  transition: background 0.15s ease;
}

.radio-group-card + .radio-group-card {
  border-top: 1px solid var(--beacon-hairline);
}

.radio-group-card:hover {
  background: var(--beacon-hover);
}

.radio-group-card__art {
  display: flex;
  flex-shrink: 0;
  gap: 4px;
}

.radio-group-card__logo.cover-art {
  background: transparent;
}

.radio-group-card__empty {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 8px;
  color: rgba(var(--v-theme-on-surface), 0.45);
  background: rgb(var(--v-theme-surface-bright));
}

.radio-group-card__info {
  flex: 1 1 auto;
  min-width: 0;
}

.radio-group-card__name {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 1.15rem;
  font-weight: 600;
}

.radio-group-card--current .radio-group-card__name {
  color: rgb(var(--v-theme-primary));
}

.radio-group-card__clip,
.radio-group-card__stations {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.radio-group-card__bars {
  display: inline-flex;
  flex-shrink: 0;
  align-items: flex-end;
  gap: 2px;
  height: 13px;
}

.radio-group-card__bars i {
  width: 3px;
  height: 100%;
  border-radius: 1px;
  background: rgb(var(--v-theme-primary));
  transform-origin: bottom;
  animation: radio-group-bar 1.1s ease-in-out infinite alternate;
}

.radio-group-card__bars i:nth-child(1) {
  height: 60%;
}

.radio-group-card__bars i:nth-child(2) {
  animation-delay: -0.35s;
}

.radio-group-card__bars i:nth-child(3) {
  height: 40%;
  animation-delay: -0.7s;
}

@keyframes radio-group-bar {
  to {
    transform: scaleY(0.35);
  }
}

.radio-group-card__actions {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 4px;
}

/* Below this the button would squeeze the name down to a few letters; it
 * goes under the text instead. Same cut as PlaylistCard.vue's. */
@media (max-width: 760px) {
  .radio-group-card {
    flex-wrap: wrap;
  }

  .radio-group-card__info {
    flex-basis: calc(100% - 60px);
  }

  .radio-group-card__actions {
    width: 100%;
  }
}

@media (prefers-reduced-motion: reduce) {
  .radio-group-card__bars i {
    animation: none;
  }
}
</style>

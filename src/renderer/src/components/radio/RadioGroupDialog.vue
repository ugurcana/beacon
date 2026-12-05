<template>
  <v-dialog v-model="visible" max-width="520" scrollable>
    <v-card class="beacon-dialog">
      <v-card-title>
        {{ editingId ? $t('radio.groupEditTitle') : $t('radio.groupCreateTitle') }}
      </v-card-title>

      <v-card-text class="radio-group-dialog__body">
        <v-text-field
          v-model="name"
          :label="$t('radio.groupName')"
          variant="solo-filled"
          clearable
          hide-details
          class="radio-group-dialog__name"
        />

        <v-select
          v-if="available.length"
          :model-value="null"
          :items="available"
          item-title="name"
          item-value="id"
          :label="$t('radio.groupAddStation')"
          prepend-inner-icon="mdi-plus"
          variant="solo-filled"
          density="comfortable"
          hide-details
          class="radio-group-dialog__add"
          @update:model-value="addStation"
        />

        <p v-if="!selected.length" class="text-body-small text-medium-emphasis">
          {{ $t('radio.groupNoStations') }}
        </p>

        <ol v-else class="radio-group-dialog__list">
          <li v-for="station in selected" :key="station.id" class="radio-group-dialog__row">
            <cover-art
              :radio-favicon="faviconFor(station)"
              :size="40"
              rounded
              fallback-icon="mdi-radio"
              class="radio-group-dialog__art"
            />
            <span class="radio-group-dialog__station">{{ station.name }}</span>
            <div class="radio-group-dialog__actions">
              <v-btn
                icon="mdi-arrow-up"
                variant="text"
                density="comfortable"
                size="small"
                :disabled="!canMove(station.id, -1)"
                :title="$t('radio.groupMoveUp')"
                :aria-label="$t('radio.groupMoveUp')"
                @click="moveStation(station.id, -1)"
              />
              <v-btn
                icon="mdi-arrow-down"
                variant="text"
                density="comfortable"
                size="small"
                :disabled="!canMove(station.id, 1)"
                :title="$t('radio.groupMoveDown')"
                :aria-label="$t('radio.groupMoveDown')"
                @click="moveStation(station.id, 1)"
              />
              <v-btn
                icon="mdi-close"
                variant="text"
                density="comfortable"
                size="small"
                :title="$t('radio.groupRemoveStation')"
                :aria-label="$t('radio.groupRemoveStation')"
                @click="removeStation(station.id)"
              />
            </div>
          </li>
        </ol>
      </v-card-text>

      <v-card-actions>
        <v-spacer />
        <v-btn variant="text" @click="visible = false">{{ $t('common.cancel') }}</v-btn>
        <v-btn color="primary" :disabled="!name.trim()" @click="save">
          {{ editingId ? $t('common.save') : $t('common.create') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script lang="ts">
import CoverArt from '@/components/library/CoverArt.vue'
import { useLibraryStore } from '@/stores/library'
import { useRadioGroupsStore } from '@/stores/radioGroups'
import { radioFaviconRequest, type RadioFaviconRequest } from '@/services/connect/radio'
import type { RadioGroup, RadioStation } from '@/types/library'

export default {
  name: 'RadioGroupDialog',
  components: { CoverArt },
  emits: ['saved'],
  data() {
    return {
      visible: false,
      editingId: null as string | null,
      name: '',
      stationIds: [] as string[],
    }
  },
  computed: {
    libraryStore() {
      return useLibraryStore()
    },
    selected(): RadioStation[] {
      const byId = new Map(this.libraryStore.radioStations.map((station) => [station.id, station]))
      return this.stationIds
        .map((id) => byId.get(id))
        .filter((station): station is RadioStation => station !== undefined)
    },
    available(): RadioStation[] {
      const chosen = new Set(this.stationIds)
      return this.libraryStore.radioStations.filter((station) => !chosen.has(station.id))
    },
  },
  methods: {
    open(group: RadioGroup | null): void {
      this.editingId = group?.id ?? null
      this.name = group?.name ?? ''
      this.stationIds = [...(group?.stationIds ?? [])]
      this.visible = true
    },
    addStation(stationId: unknown): void {
      if (typeof stationId !== 'string' || !stationId) return
      if (!this.stationIds.includes(stationId)) this.stationIds = [...this.stationIds, stationId]
    },
    removeStation(stationId: string): void {
      this.stationIds = this.stationIds.filter((id) => id !== stationId)
    },
    canMove(stationId: string, delta: 1 | -1): boolean {
      const index = this.stationIds.indexOf(stationId)
      const target = index + delta
      return index >= 0 && target >= 0 && target < this.stationIds.length
    },
    moveStation(stationId: string, delta: 1 | -1): void {
      const index = this.stationIds.indexOf(stationId)
      const target = index + delta
      if (index < 0 || target < 0 || target >= this.stationIds.length) return
      const stationIds = [...this.stationIds]
      ;[stationIds[index], stationIds[target]] = [stationIds[target]!, stationIds[index]!]
      this.stationIds = stationIds
    },
    faviconFor(station: RadioStation): RadioFaviconRequest | null {
      if (!station.homePageUrl && !station.favicon) return null
      return radioFaviconRequest(station.homePageUrl ?? '', 64, station.favicon ?? '')
    },
    save(): void {
      const name = this.name.trim()
      if (!name) return
      const groups = useRadioGroupsStore()
      if (this.editingId) {
        groups.rename(this.editingId, name)
        groups.setStations(this.editingId, this.stationIds)
      } else {
        const group = groups.create(name)
        if (group) groups.setStations(group.id, this.stationIds)
      }
      this.visible = false
      this.$emit('saved')
    },
  },
}
</script>

<style scoped>
.radio-group-dialog__body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.radio-group-dialog__list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.radio-group-dialog__row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 0;
}

.radio-group-dialog__row + .radio-group-dialog__row {
  border-top: 1px solid var(--beacon-hairline);
}

.radio-group-dialog__art {
  flex-shrink: 0;
}

.radio-group-dialog__station {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.radio-group-dialog__actions {
  display: flex;
  flex-shrink: 0;
  gap: 2px;
}
</style>

<template>
  <v-dialog v-model="visible" max-width="400">
    <v-card>
      <v-card-title>{{ $t('radio.groupDeleteTitle') }}</v-card-title>
      <v-card-text>{{ $t('radio.groupDeleteConfirm', { name }) }}</v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn variant="text" @click="visible = false">{{ $t('common.cancel') }}</v-btn>
        <v-btn color="error" @click="confirm">{{ $t('common.delete') }}</v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script lang="ts">
import { useRadioGroupsStore } from '@/stores/radioGroups'
import type { RadioGroup } from '@/types/library'

/** Same confirmation pattern as PlaylistDeleteDialog.vue: a rename-sized
 * dialog, the name it is about to remove, and the destructive button last. */
export default {
  name: 'RadioGroupDeleteDialog',
  emits: ['deleted'],
  data() {
    return {
      visible: false,
      name: '',
      groupId: '',
    }
  },
  methods: {
    open(group: RadioGroup): void {
      this.groupId = group.id
      this.name = group.name
      this.visible = true
    },
    confirm(): void {
      useRadioGroupsStore().remove(this.groupId)
      this.visible = false
      this.$emit('deleted', this.groupId)
    },
  },
}
</script>

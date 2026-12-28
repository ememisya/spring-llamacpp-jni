<template>
  <v-dialog
    model-value
    max-width="500"
    :persistent="busy"
    @update:model-value="!$event && emit('close')"
  >
    <v-card>
      <v-card-title class="text-wrap">
        <StateName
          :id="selected.id"
          :key="selected.id"
          :name="selected.name"
          :readonly="busy || deleting"
          @renamed="(id, name) => emit('renamed', id, name)"
        />
      </v-card-title>
      <v-card-text>
        <p class="mb-2">
          <strong>{{ t('databaseIDTitle') }}:</strong> {{ selected.id }}
        </p>
        <p class="mb-2">
          <strong>{{ t('loggedTimeTitle') }}:</strong>
          {{ formatStateTime(selected.timestamp) }}
        </p>
        <p>
          <strong>{{ t('stateModelCount') }}:</strong>
          {{ selected.modelCount }}
        </p>

        <v-alert type="info" variant="tonal" density="compact" class="mt-4">
          {{ t('restoreStateHint') }}
        </v-alert>
        <p v-if="deleting" class="mt-3">{{ t('deleteStateConfirm') }}</p>
        <p v-if="error" role="alert" class="text-error mt-2">{{ error }}</p>
      </v-card-text>
      <v-card-actions class="flex-wrap">
        <template v-if="deleting">
          <v-spacer />
          <v-btn :disabled="busy" @click="cancelDelete">{{
            t('cancelButtonTitle')
          }}</v-btn>
          <v-btn :loading="busy" color="error" @click="remove">{{
            t('deleteStateButtonTitle')
          }}</v-btn>
        </template>
        <template v-else>
          <v-btn color="error" @click="deleting = true">{{
            t('deleteButtonTitle')
          }}</v-btn>
          <v-spacer />
          <v-btn @click="emit('close')">{{ t('closeButtonTitle') }}</v-btn>
          <v-btn
            color="primary"
            variant="flat"
            :aria-label="t('loadStateButtonTitle')"
            :disabled="!!loadDisabled"
            @click="loadState(selected.id)"
          >
            {{ t(smAndDown ? 'loadButtonTitle' : 'loadStateButtonTitle') }}
          </v-btn>
        </template>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ChatStateIdentifier } from '@/model'
  import { useDisplay } from 'vuetify'
  import { deleteChatState } from '@/api/chat-state'
  import { getRequestErrorMessage } from '@/utils/request'
  import { formatStateTime } from '@/utils/state-name'
  import StateName from './StateName.vue'

  const props = defineProps<{
    selected: ChatStateIdentifier
    loadDisabled: boolean
  }>()
  const emit = defineEmits<{
    close: []
    renamed: [id: number, name: string | null]
    deleted: [id: number]
    'load-state': [id: number]
  }>()
  const { t } = useI18n()
  const { smAndDown } = useDisplay()
  const deleting = ref(false)
  const busy = ref(false)
  const error = ref('')

  function cancelDelete() {
    error.value = ''
    deleting.value = false
  }

  function loadState(id: number) {
    if (props.loadDisabled) return
    emit('close')
    emit('load-state', id)
  }

  async function remove() {
    if (busy.value) return
    busy.value = true
    try {
      const id = props.selected.id
      await deleteChatState(id)
      emit('deleted', id)
      emit('close')
    } catch (failure) {
      error.value = getRequestErrorMessage(failure, t('deleteStateFailed'))
    } finally {
      busy.value = false
    }
  }
</script>

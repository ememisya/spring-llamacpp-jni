<template>
  <v-tabs v-model="tab" color="primary">
    <v-tab value="calendar">{{ t('stateCalendar') }}</v-tab>
    <v-tab value="list">{{ t('stateList') }}</v-tab>
  </v-tabs>
  <v-progress-linear v-if="loading" indeterminate class="my-4" />
  <v-alert v-else-if="loadError" type="error" variant="tonal" class="my-4">
    {{ loadError }}
    <v-btn variant="text" @click="refresh">{{ t('retryButtonTitle') }}</v-btn>
  </v-alert>
  <p v-else-if="!states.length" class="my-8 text-center">
    {{ t('noSavedStates') }}
  </p>
  <KeepAlive v-else>
    <StateCalendar
      v-if="tab === 'calendar'"
      :states="titledStates"
      @details="showEventDetails"
    />
    <StateTable
      v-else
      :states="titledStates"
      @details="showEventDetails"
      @renamed="renameState"
    />
  </KeepAlive>
  <StateDetailsDialog
    v-if="selected"
    :selected="selected"
    :load-disabled="!!loadDisabled"
    @close="selected = undefined"
    @renamed="renameState"
    @deleted="states = states.filter((state) => state.id !== $event)"
    @load-state="emit('load-state', $event)"
  />
</template>

<script setup lang="ts">
  import { ref, computed, onMounted } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getChatStateIdentifiers } from '@/api/chat-state'
  import { defaultStateName } from '@/utils/state-name'
  import type { ChatStateIdentifier } from '@/model'
  import { getRequestErrorMessage } from '@/utils/request'
  import StateCalendar from './StateCalendar.vue'
  import StateTable from './StateTable.vue'
  import StateDetailsDialog from './StateDetailsDialog.vue'

  const { t } = useI18n()
  defineProps<{ loadDisabled?: boolean }>()
  const emit = defineEmits<{ 'load-state': [id: number] }>()
  const tab = ref('calendar')
  const states = ref<ChatStateIdentifier[]>([])
  const loading = ref(true)
  const loadError = ref('')

  async function refresh() {
    loading.value = true
    loadError.value = ''
    try {
      states.value = await getChatStateIdentifiers()
    } catch (failure) {
      loadError.value = getRequestErrorMessage(failure, t('loadStatesFailed'))
    } finally {
      loading.value = false
    }
  }
  onMounted(refresh)

  const selected = ref<ChatStateIdentifier>()
  const titledStates = computed(() =>
    states.value.map((state) => ({
      ...state,
      title: state.name || defaultStateName(state.id, t('savedStateTitle')),
    })),
  )

  function showEventDetails(id: number) {
    selected.value = states.value.find((state) => state.id === id)
  }

  function renameState(id: number, name: string | null) {
    const state = states.value.find((item) => item.id === id)
    if (state) state.name = name
  }
</script>

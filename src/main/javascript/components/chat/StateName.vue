<template>
  <button
    v-if="!editing"
    type="button"
    class="state-name text-start text-decoration-underline"
    :title="t('renameState')"
    @click="edit"
  >
    {{ name || fallback }}
  </button>
  <v-text-field
    v-else
    v-model="draft"
    class="state-name-input"
    :aria-label="t('stateName')"
    :placeholder="fallback"
    :maxlength="160"
    :error-messages="error"
    :loading="saving"
    :readonly="saving"
    density="compact"
    variant="underlined"
    hide-details
    autofocus
    @keydown.enter.stop.prevent="save"
    @keydown.esc.stop.prevent="cancel"
    @blur="save"
  />
</template>

<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { putStateName } from '@/api/chat-state'
  import { getRequestErrorMessage } from '@/utils/request'
  import { defaultStateName } from '@/utils/state-name'

  const props = defineProps<{
    id: number
    name: string | null
    readonly: boolean
  }>()
  const emit = defineEmits<{ renamed: [id: number, name: string | null] }>()
  const { t } = useI18n()
  const fallback = computed(() =>
    defaultStateName(props.id, t('savedStateTitle')),
  )
  const editing = ref(false)
  const saving = ref(false)
  const draft = ref('')
  const error = ref('')

  function edit() {
    if (!props.readonly) {
      error.value = ''
      draft.value = props.name ?? ''
      editing.value = true
    }
  }

  function cancel() {
    if (!saving.value) editing.value = false
  }

  async function save() {
    if (!editing.value || saving.value) return
    const next = draft.value.trim() || null
    if (next === props.name) {
      cancel()
      return
    }
    saving.value = true
    try {
      await putStateName(props.id, { name: next })
      editing.value = false
      emit('renamed', props.id, next)
    } catch (failure) {
      error.value = getRequestErrorMessage(failure, t('renameStateFailed'))
    } finally {
      saving.value = false
    }
  }
</script>

<style scoped>
  .state-name {
    overflow-wrap: anywhere;
    white-space: normal;
    max-width: 100%;
  }

  .state-name-input {
    overflow-wrap: anywhere;
  }
</style>

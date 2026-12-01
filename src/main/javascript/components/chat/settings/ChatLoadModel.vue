<template>
  <v-sheet class="chat-load-model">
    <v-card class="w-100 pa-4" variant="flat">
      <v-card-title class="px-0 pt-0 pb-3">{{
        t('manageSettingsTitle')
      }}</v-card-title>
      <div class="d-flex flex-wrap ga-2">
        <v-btn
          size="small"
          variant="tonal"
          :disabled="disabled"
          @click="openEditor(false)"
        >
          {{ t('addModelEntry') }}
        </v-btn>
        <v-btn
          v-if="models.length"
          size="small"
          variant="text"
          :disabled="disabled"
          @click="openEditor(true)"
        >
          {{ t('registeredModelsTitle') }}
        </v-btn>
        <slot name="actions" />
      </div>
    </v-card>

    <v-card class="pb-5 pl-5 pr-5">
      <div v-if="activeModel" class="text-caption pb-3 pt-3">
        <div>{{ t('selectedModelLabel') }}:</div>

        <div>{{ activeModel.label }}</div>
      </div>
      <div v-if="chatModels.length" class="d-flex align-center ga-2">
        <v-select
          v-model="selectedId"
          :items="chatModels"
          :label="t('chatModelLabel')"
          item-title="label"
          item-value="id"
          :disabled="disabled"
          :menu-props="{ contentClass: 'drawer-model-menu' }"
          hide-details
          density="compact"
        />
        <v-btn
          color="primary"
          :disabled="disabled || selectedId === null"
          @click="load"
        >
          {{ t('loadButtonTitle') }}
        </v-btn>
      </div>
      <div v-else class="mt-3 text-body-2">{{ t('noChatModel') }}</div>
    </v-card>

    <v-dialog
      v-model="editorOpen"
      persistent
      max-width="520"
      content-class="drawer-model-menu"
    >
      <v-card :title="dialogTitle">
        <template v-if="confirmingDelete && editingEntry">
          <v-card-text>
            {{ t('deleteModelEntryConfirm', { label: editingEntry.label }) }}
            <v-alert
              v-if="editorError"
              class="mt-3"
              type="error"
              density="compact"
            >
              {{ editorError }}
            </v-alert>
          </v-card-text>
          <v-card-actions>
            <v-spacer />
            <v-btn :disabled="busy" @click="setDeleteConfirmation(false)">
              {{ t('cancelModelEntry') }}
            </v-btn>
            <v-btn
              color="error"
              :loading="busy"
              :disabled="disabled"
              @click="remove"
            >
              {{ t('deleteModelEntry') }}
            </v-btn>
          </v-card-actions>
        </template>
        <v-form v-else @submit.prevent="save">
          <v-card-text>
            <v-autocomplete
              v-if="editing"
              :model-value="editingId"
              :items="models"
              :label="t('modelEntryToEdit')"
              :item-title="editorModelTitle"
              item-value="id"
              :disabled="busy"
              :menu-props="{ contentClass: 'drawer-model-menu' }"
              @update:model-value="selectEntry"
            />
            <template v-if="!editing || editingId !== null">
              <v-text-field
                v-model="draft.label"
                :label="t('modelEntryLabel')"
                maxlength="255"
                required
                :disabled="busy"
              />
              <v-text-field
                v-model="draft.path"
                :label="t('modelFilePath')"
                maxlength="4096"
                required
                :disabled="busy"
              />
              <v-text-field
                v-model.number="draft.gpuLayers"
                :label="t('gpuLayersLabel')"
                :hint="t('gpuLayersHint')"
                type="number"
                min="-1"
                step="1"
                required
                :disabled="busy"
              />
              <v-select
                v-model="draft.purpose"
                :items="purposes"
                :label="t('modelPurposeLabel')"
                :disabled="busy"
              />
              <template v-if="editingEntry">
                <v-btn
                  block
                  variant="tonal"
                  type="button"
                  :aria-expanded="showParams"
                  :loading="loadingParams"
                  :disabled="busy || disabled"
                  @click="toggleParams"
                >
                  {{ t('modelParametersTitle') }}
                </v-btn>
                <ModelChatParams
                  v-if="showParams && profile"
                  class="mt-4"
                  :settings="profile"
                  :purpose="editingEntry.purpose"
                  :disabled="busy || disabled"
                  @update:settings="updateProfile"
                />
              </template>
            </template>
            <v-alert
              v-if="editorError"
              class="mt-3"
              type="error"
              density="compact"
              >{{ editorError }}</v-alert
            >
          </v-card-text>
          <v-card-actions>
            <v-btn
              v-if="editingEntry"
              color="error"
              type="button"
              :disabled="busy || disabled"
              @click="setDeleteConfirmation(true)"
            >
              {{ t('deleteModelEntry') }}
            </v-btn>
            <v-spacer />
            <v-btn :disabled="busy" @click="editorOpen = false">{{
              t('cancelModelEntry')
            }}</v-btn>
            <v-btn
              color="primary"
              type="submit"
              :loading="busy"
              :disabled="!validDraft || disabled"
            >
              {{ t('saveModelEntry') }}
            </v-btn>
          </v-card-actions>
        </v-form>
      </v-card>
    </v-dialog>
  </v-sheet>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import {
    deleteModelEntry,
    getChatParams,
    postModelEntry,
    putChatParams,
    putModelEntry,
  } from '@/api/model-entry'
  import type { ChatParams, ModelEntry, ModelEntryRequest } from '@/types'
  import { getRequestErrorMessage } from '@/utils/request'
  import ModelChatParams from './ModelChatParams.vue'

  const props = withDefaults(
    defineProps<{
      models: ModelEntry[]
      activeModelId: number | null
      disabled?: boolean
      readModelParams?: (id: number) => Promise<ChatParams>
      saveModelParams?: (id: number, settings: ChatParams) => Promise<unknown>
    }>(),
    {
      disabled: false,
      readModelParams: getChatParams,
      saveModelParams: putChatParams,
    },
  )

  const emit = defineEmits<{
    (e: 'model-selected', value: number): void
    (e: 'entry-saved', entry: ModelEntry): void
    (e: 'entry-deleted', id: number): void
  }>()

  const { t } = useI18n()
  const chatModels = computed(() =>
    props.models.filter((entry) => entry.purpose === 'CHAT'),
  )
  const activeModel = computed(() =>
    props.models.find((entry) => entry.id === props.activeModelId),
  )
  const selectedId = ref<number | null>(null)

  watch(
    [() => props.activeModelId, chatModels],
    ([activeId, entries]) => {
      selectedId.value =
        entries.find((entry) => entry.id === activeId)?.id ??
        entries[0]?.id ??
        null
    },
    { immediate: true },
  )

  const editorOpen = ref(false)
  const editing = ref(false)
  const editingId = ref<number | null>(null)
  const editingEntry = computed(() =>
    props.models.find((model) => model.id === editingId.value),
  )
  const confirmingDelete = ref(false)
  const dialogTitle = computed(() => {
    if (confirmingDelete.value) return t('deleteModelEntry')
    return t(editing.value ? 'registeredModelsTitle' : 'addModelEntry')
  })
  const busy = ref(false)
  const editorError = ref('')
  const showParams = ref(false)
  const loadingParams = ref(false)
  const profile = ref<ChatParams | null>(null)
  let paramsRequest = 0
  const draft = ref<ModelEntryRequest>({
    label: '',
    path: '',
    gpuLayers: 0,
    purpose: 'CHAT',
  })

  const purposes = computed(() => [
    { title: t('chatModelLabel'), value: 'CHAT' },
    { title: t('bertModelPurpose'), value: 'BERT_ENCODER' },
    { title: t('t5ModelPurpose'), value: 'T5_ENCODER' },
    { title: t('ttsModelPurpose'), value: 'TTS' },
  ])
  const validDraft = computed(
    () =>
      (!editing.value || editingId.value !== null) &&
      draft.value.label.trim() &&
      draft.value.path.trim() &&
      Number.isInteger(draft.value.gpuLayers) &&
      draft.value.gpuLayers >= -1 &&
      draft.value.gpuLayers <= 2147483647,
  )

  function load() {
    if (selectedId.value !== null) emit('model-selected', selectedId.value)
  }

  function openEditor(isEditing: boolean) {
    editing.value = isEditing
    setDeleteConfirmation(false)
    selectEntry(null)
    editorOpen.value = true
  }

  function editorModelTitle(entry: ModelEntry): string {
    const role = purposes.value.find((item) => item.value === entry.purpose)
    return role ? `${entry.label} (${role.title})` : entry.label
  }

  function selectEntry(id: number | null) {
    paramsRequest++
    showParams.value = false
    loadingParams.value = false
    profile.value = null
    editingId.value = id
    editorError.value = ''
    const entry = editingEntry.value
    draft.value = entry
      ? {
          label: entry.label,
          path: entry.path,
          gpuLayers: entry.gpuLayers,
          purpose: entry.purpose,
        }
      : { label: '', path: '', gpuLayers: 0, purpose: 'CHAT' }
  }

  async function toggleParams() {
    showParams.value = !showParams.value
    const id = editingId.value
    if (!showParams.value || id === null || profile.value) return
    const request = ++paramsRequest
    loadingParams.value = true
    editorError.value = ''
    try {
      const settings = await props.readModelParams(id)
      if (request === paramsRequest) profile.value = settings
    } catch (error: unknown) {
      if (request !== paramsRequest) return
      showParams.value = false
      editorError.value = getRequestErrorMessage(
        error,
        t('loadModelSettingsFailed'),
      )
    } finally {
      if (request === paramsRequest) loadingParams.value = false
    }
  }

  async function updateProfile(settings: ChatParams) {
    const id = editingId.value
    if (id === null || busy.value || props.disabled) return
    const request = ++paramsRequest
    const previous = profile.value
    profile.value = settings
    editorError.value = ''
    try {
      await props.saveModelParams(id, settings)
    } catch (error: unknown) {
      if (request !== paramsRequest) return
      profile.value = previous
      editorError.value = getRequestErrorMessage(
        error,
        t('saveModelDefaultsFailed'),
      )
    }
  }

  function setDeleteConfirmation(value: boolean) {
    editorError.value = ''
    confirmingDelete.value = value
  }

  async function remove() {
    const entry = editingEntry.value
    if (!entry || busy.value || props.disabled) return
    busy.value = true
    editorError.value = ''
    try {
      await deleteModelEntry(entry.id)
      editorOpen.value = false
      emit('entry-deleted', entry.id)
    } catch (error: unknown) {
      editorError.value = getRequestErrorMessage(
        error,
        t('deleteModelEntryFailed'),
      )
    } finally {
      busy.value = false
    }
  }

  async function save() {
    if (busy.value || props.disabled || !validDraft.value) return
    busy.value = true
    editorError.value = ''
    try {
      const id = editingId.value
      const entry = await (id === null
        ? postModelEntry(draft.value)
        : putModelEntry(id, draft.value))
      editorOpen.value = false
      emit('entry-saved', entry)
    } catch (error: unknown) {
      editorError.value = getRequestErrorMessage(
        error,
        t('saveModelEntryFailed'),
      )
    } finally {
      busy.value = false
    }
  }
</script>

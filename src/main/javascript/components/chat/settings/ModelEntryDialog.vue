<template>
  <v-dialog
    v-model="editorOpen"
    persistent
    max-width="520"
    :content-props="menuProps.contentProps"
  >
    <v-card :title="dialogTitle" :class="{ 'parameters-only': parametersOnly }">
      <ModelDeleteConfirmation
        v-if="confirmingDelete && editingEntry"
        :label="editingEntry.label"
        :error="editorError"
        :busy="busy"
        :disabled="disabled"
        @cancel="setDeleteConfirmation(false)"
        @confirm="remove"
      />
      <v-form v-else @submit.prevent="createEntry">
        <v-card-text>
          <v-autocomplete
            v-if="editing && !parametersOnly"
            :model-value="editingId"
            :items="models"
            :label="t('modelEntryToEdit')"
            :item-title="editorModelTitle"
            item-value="id"
            :disabled="busy"
            :menu-props="menuProps"
            @update:model-value="selectEntry"
          />
          <template v-if="!editing || editingId !== null">
            <template v-if="!parametersOnly">
              <ModelEntryFields
                v-model="draft"
                :purposes="purposes"
                :is-projector="isProjector"
                :disabled="busy || !!disabled"
                @save="saveEntryField"
                @purpose="changePurpose"
              />
              <v-btn
                v-if="
                  editingEntry &&
                  !isProjector &&
                  !automaticBackend(draft.purpose)
                "
                block
                variant="tonal"
                type="button"
                :aria-expanded="showParams"
                :loading="loadingParams"
                :disabled="busy || parametersDisabled"
                @click="toggleParams"
              >
                {{ t('modelParametersTitle') }}
              </v-btn>
            </template>
            <ImageModelParams
              v-if="
                isFlux &&
                !automaticBackend(draft.purpose) &&
                (!editingEntry || showParams)
              "
              :key="editingEntry?.id ?? draft.purpose"
              class="mt-4"
              :purpose="draft.purpose"
              :gpu-layers="draft.gpuLayers"
              :context-size="profile?.contextSize"
              :params="modelParams.fluxParams"
              :adapter-weight="editingEntry?.adapterWeight ?? null"
              :disabled="busy || !!disabled || savingModelParams"
              @update:adapter-weight="changeAdapterWeight"
              @update:gpu-layers="changeGpuLayers"
              @update:context-size="
                profile && updateProfile({ ...profile, contextSize: $event })
              "
              @update:params="updateModelParams('fluxParams', $event)"
            />
            <div
              v-if="
                editingEntry &&
                showParams &&
                !isProjector &&
                (!isFlux || draft.purpose === 'FLUX_PUP')
              "
              :key="`params-${editingEntry.id}`"
            >
              <ScenePromptModelParams
                v-if="
                  draft.purpose === 'SCENE_PROMPT' &&
                  modelParams.scenePromptParams
                "
                class="mt-4"
                :params="modelParams.scenePromptParams"
                :disabled="controlsDisabled"
                @update:params="updateModelParams('scenePromptParams', $event)"
              />
              <template v-if="profile">
                <SummaryModelParams
                  v-if="draft.purpose === 'SUMMARY'"
                  class="mt-4"
                  :params="modelParams.summaryParams"
                  :system-message="profile.systemMessage ?? ''"
                  :disabled="controlsDisabled"
                  @update:system-message="
                    updateProfile({ ...profile, systemMessage: $event })
                  "
                  @update:params="updateModelParams('summaryParams', $event)"
                />
                <TtsModelParams
                  v-if="engine"
                  :key="editingEntry.id"
                  :engine="engine"
                  :model-id="editingEntry.id"
                  class="mt-4"
                  :params="modelParams.ttsParams"
                  :context-size="profile.contextSize"
                  :disabled="controlsDisabled"
                  @update:params="updateModelParams('ttsParams', $event)"
                />
                <ModelChatParams
                  class="mt-4"
                  :settings="profile"
                  :purpose="editingEntry.purpose"
                  :disabled="controlsDisabled"
                  @update:settings="updateProfile"
                />
                <TtsDescriptionRulesDialog
                  v-if="engine?.descriptions"
                  :model-id="editingEntry.id"
                  :disabled="controlsDisabled"
                />
              </template>
            </div>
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
            v-if="editingEntry && !parametersOnly"
            color="error"
            type="button"
            :disabled="busy || !!disabled"
            @click="setDeleteConfirmation(true)"
          >
            {{ t(smAndDown ? 'deleteButtonTitle' : 'deleteModelEntry') }}
          </v-btn>
          <v-spacer />
          <v-btn
            :color="editing ? 'primary' : undefined"
            type="button"
            :aria-busy="busy || savingProfiles > 0"
            :disabled="loadingParams"
            @click="done"
          >
            {{ t('doneButtonTitle') }}
          </v-btn>
          <v-btn
            v-if="!editing"
            color="primary"
            type="submit"
            :loading="busy"
            :disabled="!validDraft || !!disabled"
          >
            {{ t('addModelEntry') }}
          </v-btn>
        </v-card-actions>
      </v-form>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useDisplay } from 'vuetify'
  import {
    deleteModelEntry,
    postModelEntry,
    patchModelEntry,
  } from '@/api/model-entry'
  import type { ChatParams, ModelEntry } from '@/domain'
  import type { ModelEntryRequest } from '@/model'
  import { replaceFields, type PatchOperation } from '@/utils/json-patch'
  import { getRequestErrorMessage } from '@/utils/request'
  import { DEFAULT_SUMMARY_PARAMS, DEFAULT_TTS_PARAMS } from '@/types'
  import ModelChatParams from './ModelChatParams.vue'
  import ImageModelParams from './ImageModelParams.vue'
  import ScenePromptModelParams from './ScenePromptModelParams.vue'
  import SummaryModelParams from './SummaryModelParams.vue'
  import { speechEngine, speechEngines, speechProjectors } from '@/utils/speech'
  import TtsModelParams from './TtsModelParams.vue'
  import TtsDescriptionRulesDialog from './TtsDescriptionRulesDialog.vue'
  import { IMAGE_STAGES, automaticBackend } from '@/types/image'
  import ModelDeleteConfirmation from './ModelDeleteConfirmation.vue'
  import ModelEntryFields from './ModelEntryFields.vue'

  const props = defineProps<{
    models: ModelEntry[]
    disabled: boolean
    parametersDisabled: boolean
    readModelParams: (id: number) => Promise<ChatParams>
    saveModelParams: (
      id: number,
      changes: Partial<ChatParams>,
    ) => Promise<unknown>
  }>()

  const emit = defineEmits<{
    (e: 'entry-saved', entry: ModelEntry): void
    (e: 'params-saved', entry: ModelEntry): void
    (e: 'entry-deleted', id: number): void
  }>()

  const { t } = useI18n()
  const { smAndDown } = useDisplay()
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const editorOpen = ref(false)
  const parametersOnly = ref(false)
  const editing = ref(false)
  const editingId = ref<number | null>(null)
  const editingEntry = computed(() =>
    props.models.find((model) => model.id === editingId.value),
  )
  const confirmingDelete = ref(false)
  const dialogTitle = computed(() => {
    if (parametersOnly.value)
      return `${t('modelParametersTitle')} · ${draft.value.label}`
    if (confirmingDelete.value) return t('deleteModelEntry')
    return t(editing.value ? 'registeredModelsTitle' : 'addModelEntry')
  })
  const busy = ref(false)
  const editorError = ref('')
  const showParams = ref(false)
  const loadingParams = ref(false)
  const profile = ref<ChatParams | null>(null)
  const savingProfiles = ref(0)
  const savingModelParams = ref(false)
  const controlsDisabled = computed(
    () => busy.value || props.parametersDisabled || savingModelParams.value,
  )
  function parametersFor(entry?: ModelEntry) {
    return {
      fluxParams: entry?.fluxParams,
      scenePromptParams: entry?.scenePromptParams,
      summaryParams: entry?.summaryParams ?? DEFAULT_SUMMARY_PARAMS,
      ttsParams: entry?.ttsParams ?? DEFAULT_TTS_PARAMS,
    }
  }
  const modelParams = ref(parametersFor())
  let closeAfterSave = false
  let paramsRequest = 0
  const draft = ref<ModelEntryRequest>({
    label: '',
    path: '',
    gpuLayers: -1,
    purpose: 'CHAT',
  })

  const engine = computed(() => speechEngine(draft.value.purpose))
  const isProjector = computed(() =>
    speechProjectors.some(({ purpose }) => purpose === draft.value.purpose),
  )
  const isFlux = computed(() => draft.value.purpose.startsWith('FLUX'))
  const purposes = computed(() => [
    { title: t('chatModelLabel'), value: 'CHAT' },
    { title: t('summaryModelPurpose'), value: 'SUMMARY' },
    { title: t('bertModelPurpose'), value: 'BERT_ENCODER' },
    { title: t('t5ModelPurpose'), value: 'T5_ENCODER' },
    ...[...speechEngines, ...speechProjectors].map(({ label, purpose }) => ({
      title: t(label),
      value: purpose,
    })),
    ...IMAGE_STAGES.map(({ label, purpose }) => ({
      title: t(label),
      value: purpose,
    })),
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

  function openParameters(id: number) {
    if (!props.models.some((entry) => entry.id === id)) return
    openEditor(true, id)
    void toggleParams()
  }

  defineExpose({ openEditor, openParameters })

  function openEditor(isEditing: boolean, parameterId: number | null = null) {
    parametersOnly.value = parameterId !== null
    closeAfterSave = false
    editing.value = isEditing
    setDeleteConfirmation(false)
    selectEntry(parameterId)
    editorOpen.value = true
  }

  function done() {
    if (busy.value || savingProfiles.value > 0) closeAfterSave = true
    else editorOpen.value = false
  }

  watch([busy, savingProfiles], ([entryPending, profilesPending]) => {
    if (entryPending || profilesPending > 0 || !closeAfterSave) return
    closeAfterSave = false
    if (!editorError.value) editorOpen.value = false
  })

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
    modelParams.value = parametersFor(entry)
    draft.value = entry
      ? {
          label: entry.label,
          path: entry.path,
          gpuLayers: entry.gpuLayers,
          purpose: entry.purpose,
        }
      : { label: '', path: '', gpuLayers: -1, purpose: 'CHAT' }
  }

  async function toggleParams() {
    showParams.value = !showParams.value
    const id = editingId.value
    if (!showParams.value || id === null || profile.value) return
    if (
      isFlux.value &&
      !['FLUX_ENCODER', 'FLUX_PUP'].includes(draft.value.purpose)
    )
      return
    const request = ++paramsRequest
    loadingParams.value = true
    editorError.value = ''
    try {
      const settings = await props.readModelParams(id)
      if (request !== paramsRequest) return
      profile.value = settings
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
    const previous = profile.value
    if (id === null || !previous || busy.value || props.parametersDisabled)
      return
    const changes = changedFields(previous, settings)
    if (!Object.keys(changes).length) return
    const request = ++paramsRequest
    profile.value = settings
    editorError.value = ''
    savingProfiles.value++
    try {
      await props.saveModelParams(id, changes)
    } catch (error: unknown) {
      if (request !== paramsRequest) return
      profile.value = previous
      editorError.value = getRequestErrorMessage(
        error,
        t('saveModelDefaultsFailed'),
      )
    } finally {
      savingProfiles.value--
    }
  }

  function changedFields<T extends object>(
    previous: T,
    settings: T,
  ): Partial<T> {
    return Object.fromEntries(
      Object.entries(settings).filter(
        ([key, value]) => !Object.is(Reflect.get(previous, key), value),
      ),
    ) as Partial<T>
  }

  async function updateModelParams<K extends keyof typeof modelParams.value>(
    field: K,
    settings: (typeof modelParams.value)[K],
  ) {
    const previous = modelParams.value[field]
    if (!previous || !settings) return
    const changes = changedFields(previous, settings)
    const updated = await saveRegistrationParams(
      replaceFields(changes, `/${field}`),
    )
    if (updated && editingId.value === updated.id) {
      // Keep defaults normalized by the server in the active editor.
      modelParams.value = {
        ...modelParams.value,
        [field]: updated[field] ?? settings,
      }
    }
  }

  function changeAdapterWeight(adapterWeight: number) {
    if (editingEntry.value?.adapterWeight !== adapterWeight)
      void saveRegistrationParams(replaceFields({ adapterWeight }))
  }

  async function saveRegistrationParams(operations: PatchOperation[]) {
    const id = editingId.value
    if (id === null || controlsDisabled.value || !operations.length) return
    editorError.value = ''
    savingModelParams.value = true
    savingProfiles.value++
    try {
      const updated = await patchModelEntry(id, operations)
      emit('params-saved', updated)
      return updated
    } catch (error) {
      if (editingId.value === id) {
        editorError.value = getRequestErrorMessage(
          error,
          t('saveModelDefaultsFailed'),
        )
      }
      return undefined
    } finally {
      savingModelParams.value = false
      savingProfiles.value--
    }
  }

  function changeGpuLayers(layers: number) {
    draft.value.gpuLayers = layers
    void saveEntryField('gpuLayers')
  }

  function changePurpose(purpose: ModelEntryRequest['purpose']) {
    draft.value.purpose = purpose
    void saveEntryField('purpose')
  }

  async function saveEntryField(field: keyof ModelEntryRequest) {
    const entry = editingEntry.value
    if (
      !editing.value ||
      !entry ||
      busy.value ||
      props.disabled ||
      draft.value[field] === entry[field]
    )
      return
    const changes = { [field]: draft.value[field] }
    busy.value = true
    editorError.value = ''
    try {
      const updated = await patchModelEntry(entry.id, replaceFields(changes))
      Object.assign(draft.value, { [field]: updated[field] })
      if (field === 'purpose') {
        paramsRequest++
        loadingParams.value = false
        showParams.value = false
        profile.value = null
        modelParams.value = parametersFor(updated)
      }
      emit('entry-saved', updated)
    } catch (error: unknown) {
      Object.assign(draft.value, { [field]: entry[field] })
      editorError.value = getRequestErrorMessage(
        error,
        t('saveModelEntryFailed'),
      )
    } finally {
      busy.value = false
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

  async function createEntry() {
    if (editing.value || busy.value || props.disabled || !validDraft.value)
      return
    busy.value = true
    editorError.value = ''
    try {
      const entry = await postModelEntry(draft.value)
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

<style scoped>
  .parameters-only :deep(.v-card-title) {
    white-space: normal;
    overflow-wrap: anywhere;
  }
</style>

<template>
  <v-sheet>
    <v-card class="w-100 pa-4" variant="flat">
      <v-card-title class="px-0 pt-0 pb-3">{{
        t('manageSettingsTitle')
      }}</v-card-title>
      <div class="d-flex flex-wrap ga-2">
        <v-btn
          size="small"
          variant="text"
          :disabled="!!disabled"
          @click="editor?.openEditor(false)"
        >
          {{ t('addModelEntry') }}
        </v-btn>
        <v-btn
          v-if="models.length"
          size="small"
          variant="text"
          :disabled="parametersDisabled"
          @click="editor?.openEditor(true)"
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
          :disabled="!!disabled"
          :menu-props="menuProps"
          hide-details
          density="compact"
        />
        <v-btn
          color="primary"
          :aria-label="t('loadModelButtonTitle')"
          :disabled="!!disabled || selectedId === null"
          @click="load"
        >
          {{ t('loadButtonTitle') }}
        </v-btn>
      </div>
      <div v-else class="mt-3 text-body-2">{{ t('noChatModel') }}</div>
    </v-card>

    <ModelEntryDialog
      ref="editor"
      :models="models"
      :disabled="props.disabled"
      :parameters-disabled="parametersDisabled"
      :read-model-params="props.readModelParams"
      :save-model-params="props.saveModelParams"
      @entry-saved="emit('entry-saved', $event)"
      @params-saved="emit('params-saved', $event)"
      @entry-deleted="emit('entry-deleted', $event)"
    />
  </v-sheet>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getChatParams, patchChatParams } from '@/api/model-entry'
  import type { ChatParams, ModelEntry } from '@/domain'
  import { replaceFields } from '@/utils/json-patch'
  import ModelEntryDialog from './ModelEntryDialog.vue'

  const props = withDefaults(
    defineProps<{
      models: ModelEntry[]
      activeModelId: number | null
      disabled?: boolean
      allowModelParams?: boolean
      readModelParams?: (id: number) => Promise<ChatParams>
      saveModelParams?: (
        id: number,
        changes: Partial<ChatParams>,
      ) => Promise<unknown>
    }>(),
    {
      disabled: false,
      allowModelParams: false,
      readModelParams: getChatParams,
      saveModelParams: (id, changes) =>
        patchChatParams(id, replaceFields(changes)),
    },
  )

  const emit = defineEmits<{
    (e: 'model-selected', value: number): void
    (e: 'entry-saved', entry: ModelEntry): void
    (e: 'params-saved', entry: ModelEntry): void
    (e: 'entry-deleted', id: number): void
  }>()

  const { t } = useI18n()
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const parametersDisabled = computed(
    () => props.disabled && !props.allowModelParams,
  )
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

  function load() {
    if (selectedId.value !== null) emit('model-selected', selectedId.value)
  }

  const editor = ref<InstanceType<typeof ModelEntryDialog>>()
  defineExpose({
    openParameters: (id: number) => editor.value?.openParameters(id),
  })
</script>

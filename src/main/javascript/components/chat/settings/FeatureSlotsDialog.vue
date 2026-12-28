<template>
  <v-btn
    size="small"
    variant="text"
    :disabled="disabled || loading"
    @click="show"
  >
    {{ t('featureSlotsTitle') }}
  </v-btn>
  <v-dialog
    v-model="open"
    persistent
    scrollable
    max-width="580"
    :content-props="menuProps.contentProps"
  >
    <v-card :title="t('featureSlotsTitle')">
      <v-card-text>
        <v-progress-linear v-if="loading" indeterminate />
        <template v-if="draft">
          <p class="text-body-2 mb-4">{{ t('featureSlotsHelp') }}</p>
          <SpeechFeatureSlots
            :models="models"
            :draft="draft"
            :saving="saving"
            @update="updateSetting"
          />
          <v-card :title="t('summaryFeatureTitle')" variant="outlined">
            <v-card-text>
              <v-select
                :model-value="draft.summaryModelId"
                :label="t('summaryModelPurpose')"
                :items="summaryModels"
                :placeholder="t('featureSlotsOff')"
                item-title="label"
                item-value="id"
                clearable
                persistent-placeholder
                :disabled="saving"
                :menu-props="menuProps"
                @update:model-value="updateSetting('summaryModelId', $event)"
              />
            </v-card-text>
          </v-card>
          <ImageFeatureSlots
            :models="models"
            :draft="draft"
            :saving="saving"
            @update="updateSetting"
          />
        </template>
        <v-alert v-if="error" type="error" density="compact">{{
          error
        }}</v-alert>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn
          color="primary"
          :loading="saving"
          :disabled="loading"
          @click="open = false"
        >
          {{ t('doneButtonTitle') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getFeatureSlots, patchFeatureSlots } from '@/api/feature-slots'
  import { replaceFields } from '@/utils/json-patch'
  import { DEFAULT_FEATURE_SLOT_OPTIONS } from '@/types'
  import type { ModelEntry, FeatureSlots } from '@/domain'
  import { getRequestErrorMessage } from '@/utils/request'
  import ImageFeatureSlots from './ImageFeatureSlots.vue'
  import SpeechFeatureSlots from './SpeechFeatureSlots.vue'

  const props = defineProps<{
    models: ModelEntry[]
    disabled?: boolean
  }>()
  const emit = defineEmits<{
    'summary-selected': [id: number | null]
    'slots-saved': [slots: FeatureSlots]
  }>()

  const { t } = useI18n()
  const summaryModels = computed(() =>
    props.models.filter(({ purpose }) => purpose === 'SUMMARY'),
  )
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const open = ref(false)
  const draft = ref<FeatureSlots | null>(null)
  const loading = ref(false)
  const saving = ref(false)
  const error = ref('')

  async function show() {
    open.value = true
    draft.value = null
    error.value = ''
    loading.value = true
    try {
      const slots = await getFeatureSlots()
      draft.value = {
        ...DEFAULT_FEATURE_SLOT_OPTIONS,
        ...slots,
      }
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, t('loadFeatureSlotsFailed'))
    } finally {
      loading.value = false
    }
  }

  async function updateSetting<K extends keyof FeatureSlots>(
    field: K,
    value: FeatureSlots[K] | undefined,
  ) {
    const previous = draft.value
    if (
      !previous ||
      saving.value ||
      props.disabled ||
      value === undefined ||
      value === previous[field]
    )
      return
    const changes = { [field]: value }
    draft.value = { ...previous, ...changes }
    error.value = ''
    saving.value = true
    try {
      draft.value = {
        ...DEFAULT_FEATURE_SLOT_OPTIONS,
        ...(await patchFeatureSlots(replaceFields(changes))),
      }
      emit('slots-saved', draft.value)
      if (field === 'summaryModelId') {
        emit('summary-selected', draft.value.summaryModelId)
      }
    } catch (failure: unknown) {
      draft.value = previous
      error.value = getRequestErrorMessage(failure, t('saveFeatureSlotsFailed'))
    } finally {
      saving.value = false
    }
  }
</script>

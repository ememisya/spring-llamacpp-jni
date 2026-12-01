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
    max-width="520"
    content-class="drawer-model-menu"
  >
    <v-card :title="t('featureSlotsTitle')">
      <v-form @submit.prevent="save">
        <v-card-text>
          <v-progress-linear v-if="loading" indeterminate />
          <template v-if="draft">
            <p class="text-body-2 mb-4">{{ t('featureSlotsHelp') }}</p>
            <v-select
              v-for="stage in stages"
              :key="stage.field"
              v-model="draft[stage.field]"
              :label="t(stage.label)"
              :items="stage.models"
              :placeholder="t('featureSlotsOff')"
              item-title="label"
              item-value="id"
              persistent-placeholder
              clearable
              :disabled="saving"
              :menu-props="{ contentClass: 'drawer-model-menu' }"
            />
          </template>
          <v-alert v-if="error" type="error" density="compact">{{
            error
          }}</v-alert>
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="saving" @click="open = false">{{
            t('cancelModelEntry')
          }}</v-btn>
          <v-btn
            type="submit"
            color="primary"
            :loading="saving"
            :disabled="disabled || loading || !draft"
          >
            {{ t('saveFeatureSlots') }}
          </v-btn>
        </v-card-actions>
      </v-form>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getFeatureSlots, putFeatureSlots } from '@/api/model-entry'
  import { showSnackbar } from '@/composables/useSnackbar'
  import type { ModelEntry, FeatureSlots } from '@/types'
  import { getRequestErrorMessage } from '@/utils/request'

  const props = defineProps<{
    models: ModelEntry[]
    disabled?: boolean
    readSlots?: () => Promise<FeatureSlots>
    saveSlots?: (slots: FeatureSlots) => Promise<FeatureSlots>
  }>()
  const emit = defineEmits<{
    (e: 'slots-saved', slots: FeatureSlots): void
  }>()

  const { t } = useI18n()
  const open = ref(false)
  const draft = ref<FeatureSlots | null>(null)
  const loading = ref(false)
  const saving = ref(false)
  const error = ref('')

  const roles = [
    {
      purpose: 'BERT_ENCODER',
      field: 'bertModelId',
      label: 'bertModelPurpose',
    },
    { purpose: 'T5_ENCODER', field: 't5ModelId', label: 't5ModelPurpose' },
    { purpose: 'TTS', field: 'ttsModelId', label: 'ttsModelPurpose' },
  ] as const
  const stages = computed(() =>
    roles.map((stage) => ({
      ...stage,
      models: props.models.filter((model) => model.purpose === stage.purpose),
    })),
  )

  async function show() {
    open.value = true
    draft.value = null
    error.value = ''
    loading.value = true
    try {
      draft.value = { ...(await (props.readSlots ?? getFeatureSlots)()) }
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, t('loadFeatureSlotsFailed'))
    } finally {
      loading.value = false
    }
  }

  async function save() {
    if (!draft.value || saving.value || props.disabled) return
    error.value = ''
    saving.value = true
    try {
      const slots = await (props.saveSlots ?? putFeatureSlots)(draft.value)
      emit('slots-saved', slots)
      open.value = false
      showSnackbar(t('savedFeatureSlotsMessage'), 'success', 2500)
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, t('saveFeatureSlotsFailed'))
    } finally {
      saving.value = false
    }
  }
</script>

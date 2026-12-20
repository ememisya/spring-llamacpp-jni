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
      <v-tabs v-if="draft" v-model="tab" color="primary">
        <v-tab value="configuration">{{
          t('featureSlotsConfiguration')
        }}</v-tab>
        <v-tab value="order">{{ t('featureSlotsOrder') }}</v-tab>
      </v-tabs>
      <v-card-text>
        <v-progress-linear v-if="loading" indeterminate />
        <v-window v-if="draft" v-model="tab">
          <v-window-item value="configuration">
            <p class="text-body-2 mb-4">{{ t('featureSlotsHelp') }}</p>
            <v-card
              v-for="section in sections"
              :key="section.scope"
              :title="t(section.label)"
              variant="outlined"
              class="mb-3"
            >
              <v-card-text>
                <v-select
                  v-for="stage in section.stages"
                  :key="stage.field"
                  :model-value="draft[stage.field]"
                  :label="t(stage.label)"
                  :items="stage.models"
                  :placeholder="t('featureSlotsOff')"
                  item-title="label"
                  item-value="id"
                  density="compact"
                  persistent-placeholder
                  clearable
                  :disabled="saving"
                  :menu-props="menuProps"
                  @update:model-value="updateSetting(stage.field, $event)"
                />
                <v-btn-toggle
                  :model-value="draft[section.scope]"
                  :aria-label="t(section.label)"
                  role="group"
                  mandatory
                  density="compact"
                  variant="outlined"
                  color="primary"
                  :disabled="saving"
                  @update:model-value="updateSetting(section.scope, $event)"
                >
                  <v-btn
                    value="PER_SENTENCE"
                    :aria-pressed="draft[section.scope] === 'PER_SENTENCE'"
                  >
                    {{ t('featureSlotsPerSentence') }}
                  </v-btn>
                  <v-btn
                    value="PER_RESPONSE"
                    :aria-pressed="draft[section.scope] === 'PER_RESPONSE'"
                  >
                    {{ t('featureSlotsPerResponse') }}
                  </v-btn>
                </v-btn-toggle>
                <template
                  v-if="
                    section.scope === 'ttsScope' && draft.t5ModelId !== null
                  "
                >
                  <v-alert
                    v-if="hasSpeechRules === false"
                    class="mt-3"
                    type="warning"
                    variant="tonal"
                    density="compact"
                  >
                    {{ t('featureSlotsMissingSpeechRules') }}
                  </v-alert>
                  <p v-else-if="averageSpeechEmotion" class="text-caption mt-3">
                    {{ t('featureSlotsAverageSpeechEmotion') }}
                  </p>
                </template>
              </v-card-text>
            </v-card>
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
            <v-card
              :title="t('imageFeatureTitle')"
              variant="outlined"
              class="mt-3"
            >
              <v-card-text>
                <v-select
                  v-for="stage in imageStages"
                  :key="stage.field"
                  :model-value="draft[stage.field]"
                  :label="t(stage.label)"
                  :items="stage.models"
                  :placeholder="t('featureSlotsOff')"
                  item-title="label"
                  item-value="id"
                  clearable
                  density="compact"
                  persistent-placeholder
                  :disabled="saving"
                  :menu-props="menuProps"
                  @update:model-value="updateSetting(stage.field, $event)"
                />
              </v-card-text>
            </v-card>
          </v-window-item>
          <v-window-item value="order">
            <v-radio-group
              :model-value="draft.loadOrder"
              :aria-label="t('featureSlotsOrder')"
              :disabled="saving"
              hide-details
              @update:model-value="
                updateSetting('loadOrder', $event ?? undefined)
              "
            >
              <v-radio
                v-for="order in orders"
                :key="order.value"
                :value="order.value"
                class="mb-3"
              >
                <template #label>
                  <span>
                    <span class="d-block text-body-1 font-weight-medium">{{
                      t(order.label)
                    }}</span>
                    <span class="d-block text-body-2">{{
                      t(order.description)
                    }}</span>
                  </span>
                </template>
              </v-radio>
            </v-radio-group>
          </v-window-item>
        </v-window>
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
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getTtsDescriptionRules } from '@/api/model-entry'
  import { getFeatureSlots, patchFeatureSlots } from '@/api/feature-slots'
  import { replaceFields } from '@/utils/json-patch'
  import { DEFAULT_FEATURE_SLOT_OPTIONS } from '@/types'
  import {
    IMAGE_STAGES,
    TRANSFORMERS,
    requiredStages,
    isFlux3,
  } from '@/types/image'
  import type { ModelEntry, FeatureSlots } from '@/domain'
  import { getRequestErrorMessage } from '@/utils/request'

  const props = defineProps<{
    models: ModelEntry[]
    disabled?: boolean
  }>()
  const emit = defineEmits<{
    'summary-selected': [id: number | null]
    'slots-saved': [slots: FeatureSlots]
  }>()

  const { t } = useI18n()
  const imageStages = computed(() => {
    const active = props.models.find(
      ({ id }) => id === draft.value?.fluxModelId,
    )?.purpose
    return IMAGE_STAGES.filter(
      ({ purpose }) =>
        purpose === 'FLUX' ||
        purpose === 'FLUX_LORA' ||
        (purpose === 'FLUX_PUP' && isFlux3(active)) ||
        requiredStages(active).includes(purpose),
    ).map((stage) => ({
      ...stage,
      label: stage.field === 'fluxModelId' ? 'fluxTransformer' : stage.label,
      models: props.models.filter(({ purpose }) =>
        stage.field === 'fluxModelId'
          ? TRANSFORMERS.includes(purpose)
          : purpose === stage.purpose,
      ),
    }))
  })
  const summaryModels = computed(() =>
    props.models.filter(({ purpose }) => purpose === 'SUMMARY'),
  )
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const open = ref(false)
  const tab = ref('configuration')
  const draft = ref<FeatureSlots | null>(null)
  const loading = ref(false)
  const saving = ref(false)
  const error = ref('')
  const hasSpeechRules = ref<boolean | null>(null)
  const averageSpeechEmotion = computed(
    () =>
      hasSpeechRules.value === true &&
      draft.value?.bertModelId != null &&
      draft.value.encoderScope === 'PER_SENTENCE' &&
      draft.value.ttsScope === 'PER_RESPONSE',
  )

  watch(
    () => (open.value ? draft.value?.ttsModelId : null),
    async (id, _, onCleanup) => {
      hasSpeechRules.value = null
      if (id == null) return
      let current = true
      onCleanup(() => {
        current = false
      })
      try {
        const { rules } = await getTtsDescriptionRules(id)
        if (current) hasSpeechRules.value = rules.length > 0
      } catch {
        // Leave rule availability unknown if the selected model's rules could not load.
      }
    },
  )

  const groups = [
    {
      scope: 'encoderScope',
      label: 'featureSlotsEmotionGroup',
      stages: [
        {
          purpose: 'BERT_ENCODER',
          field: 'bertModelId',
          label: 'bertModelPurpose',
        },
      ],
    },
    {
      scope: 'ttsScope',
      label: 'featureSlotsTtsGroup',
      stages: [
        { purpose: 'T5_ENCODER', field: 't5ModelId', label: 't5ModelPurpose' },
        { purpose: 'TTS', field: 'ttsModelId', label: 'ttsModelPurpose' },
      ],
    },
  ] as const
  const orders = [
    {
      value: 'CONCURRENT',
      label: 'featureSlotsConcurrent',
      description: 'featureSlotsConcurrentDescription',
    },
    {
      value: 'ENCODERS_FIRST',
      label: 'featureSlotsEncodersFirst',
      description: 'featureSlotsEncodersFirstDescription',
    },
    {
      value: 'SEQUENTIAL',
      label: 'featureSlotsSequential',
      description: 'featureSlotsSequentialDescription',
    },
  ] as const
  const sections = computed(() =>
    groups.map((group) => ({
      ...group,
      stages: group.stages.map((stage) => ({
        ...stage,
        models: props.models.filter((model) => model.purpose === stage.purpose),
      })),
    })),
  )

  async function show() {
    open.value = true
    tab.value = 'configuration'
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

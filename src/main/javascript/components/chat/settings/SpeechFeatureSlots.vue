<template>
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
        :placeholder="
          stage.required ? t('ttsProjectorRequired') : t('featureSlotsOff')
        "
        :error-messages="
          stage.required && draft[stage.field] == null
            ? t('ttsProjectorMissing')
            : null
        "
        item-title="label"
        item-value="id"
        density="compact"
        persistent-placeholder
        :required="stage.required"
        :clearable="!stage.required"
        :disabled="saving"
        :menu-props="menuProps"
        @update:model-value="emit('update', stage.field, $event)"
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
        @update:model-value="emit('update', section.scope, $event)"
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
          section.scope === 'ttsScope' &&
          selectedSpeech?.descriptions &&
          draft.t5ModelId !== null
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
      <SpeechLoadOrder
        v-if="section.scope === 'ttsScope'"
        :projected="!!selectedSpeech?.projector"
        :order="draft.loadOrder"
        :saving="saving"
        @update="emit('update', 'loadOrder', $event)"
      />
    </v-card-text>
  </v-card>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { getTtsDescriptionRules } from '@/api/model-entry'
  import { speechEngine } from '@/utils/speech'
  import type { ModelEntry, FeatureSlots } from '@/domain'
  import SpeechLoadOrder from './SpeechLoadOrder.vue'

  const props = defineProps<{
    models: ModelEntry[]
    draft: FeatureSlots
    saving: boolean
  }>()
  const emit = defineEmits<{
    update: [field: keyof FeatureSlots, value: FeatureSlots[keyof FeatureSlots]]
  }>()
  const { t } = useI18n()
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const selectedSpeech = computed(() =>
    speechEngine(
      props.models.find(({ id }) => id === props.draft.ttsModelId)?.purpose,
    ),
  )
  const hasSpeechRules = ref<boolean | null>(null)
  const averageSpeechEmotion = computed(
    () =>
      hasSpeechRules.value === true &&
      props.draft.bertModelId != null &&
      props.draft.encoderScope === 'PER_SENTENCE' &&
      props.draft.ttsScope === 'PER_RESPONSE',
  )

  watch(
    () => (selectedSpeech.value?.descriptions ? props.draft.ttsModelId : null),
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
    { immediate: true },
  )

  const groups = computed(
    () =>
      [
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
            selectedSpeech.value?.projector ?? {
              purpose: 'T5_ENCODER',
              field: 't5ModelId',
              label: 't5ModelPurpose',
            },
            { purpose: 'TTS', field: 'ttsModelId', label: 'speechSlotTitle' },
          ],
        },
      ] as const,
  )
  const sections = computed(() =>
    groups.value.map((group) => ({
      ...group,
      stages: group.stages.map((stage) => ({
        ...stage,
        required: stage.field === selectedSpeech.value?.projector?.field,
        models: props.models.filter((model) =>
          stage.field === 'ttsModelId'
            ? !!speechEngine(model.purpose)
            : model.purpose === stage.purpose,
        ),
      })),
    })),
  )
</script>

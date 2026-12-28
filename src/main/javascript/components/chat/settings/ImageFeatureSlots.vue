<template>
  <v-card :title="t('imageFeatureTitle')" variant="outlined" class="mt-3">
    <v-card-text>
      <v-select
        v-for="stage in imageStages"
        :key="stage.field"
        :model-value="draft[stage.field]"
        :label="t(stage.label)"
        :hint="stage.hint"
        :persistent-hint="!!stage.hint"
        :items="stage.models"
        :placeholder="t('featureSlotsOff')"
        item-title="label"
        item-value="id"
        clearable
        density="compact"
        persistent-placeholder
        :disabled="saving"
        :menu-props="menuProps"
        @update:model-value="emit('update', stage.field, $event)"
      />
    </v-card-text>
  </v-card>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ModelEntry, FeatureSlots } from '@/domain'
  import { TRANSFORMERS, imageStagesFor } from '@/types/image'
  const props = defineProps<{
    models: ModelEntry[]
    draft: FeatureSlots
    saving: boolean
  }>()
  const emit = defineEmits<{
    update: [
      field: (typeof imageStages.value)[number]['field'],
      id: number | null,
    ]
  }>()
  const { t } = useI18n()
  const menuProps = { contentProps: { 'data-drawer-overlay': '' } }
  const imageStages = computed(() => {
    const active = props.models.find(
      ({ id }) => id === props.draft.fluxModelId,
    )?.purpose
    return imageStagesFor(active).map((stage) => ({
      ...stage,
      hint: stage.hint && t(stage.hint),
      label: stage.field === 'fluxModelId' ? 'fluxTransformer' : stage.label,
      models: props.models.filter(({ purpose }) =>
        stage.field === 'fluxModelId'
          ? TRANSFORMERS.includes(purpose)
          : purpose === stage.purpose,
      ),
    }))
  })
</script>

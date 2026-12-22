<template>
  <div class="summary-model mb-4">
    <div class="d-flex align-center flex-wrap ga-2">
      <div class="summary-name flex-grow-1">
        <div class="text-caption text-medium-emphasis">
          {{ $t(details ? 'summaryModelPurpose' : 'configuredSummaryModel') }}
        </div>
        <div class="text-body-2 font-weight-medium">
          {{ details?.model ?? model?.label ?? $t('featureSlotsOff') }}
        </div>
      </div>
      <v-btn
        variant="tonal"
        size="small"
        :disabled="disabled || !model"
        @click="model && emit('parameters', model.id)"
      >
        {{ $t('parameters') }}
      </v-btn>
    </div>
    <div v-if="details" class="text-caption">
      <span v-if="details.contextPercent != null">
        {{
          $t('summaryContextIncluded', {
            percent: percentage(details.contextPercent),
          })
        }}
        ·
      </span>
      {{
        $t('summaryContextTarget', {
          percent: percentage(details.batchPercent),
        })
      }}
    </div>
    <div v-if="details && !model" class="text-caption text-medium-emphasis">
      {{ $t('summaryModelUnavailable') }}
    </div>
    <div
      v-else-if="summary && !details"
      class="text-caption text-medium-emphasis"
    >
      {{ $t('summaryDetailsUnavailable') }}
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useModelCatalogStore } from '@/store/modelCatalogStore'
  import type { ChatSummary } from '@/utils/chat-summary'

  const props = defineProps<{
    summary: ChatSummary | undefined
    disabled: boolean
  }>()
  const emit = defineEmits<{ parameters: [id: number] }>()
  const { n } = useI18n()
  const catalog = useModelCatalogStore()
  const details = computed(() => props.summary?.details)
  const model = computed(() => {
    const id = details.value?.modelId ?? catalog.summaryModelId
    return catalog.models.find(
      (entry) => entry.id === id && entry.purpose === 'SUMMARY',
    )
  })

  function percentage(value: number) {
    return n(value / 100, { style: 'percent', maximumFractionDigits: 1 })
  }
</script>

<style scoped>
  .summary-name {
    flex-basis: 10rem;
    overflow-wrap: anywhere;
  }
</style>

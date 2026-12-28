<template>
  <v-expansion-panels variant="accordion" class="mt-3" flat>
    <v-expansion-panel>
      <v-expansion-panel-title class="px-2 font-weight-medium">
        {{ t('featureSlotsOrder') }}
      </v-expansion-panel-title>
      <v-expansion-panel-text>
        <v-radio-group
          :model-value="selectedOrder"
          :aria-label="t('featureSlotsOrder')"
          :disabled="saving"
          hide-details
          @update:model-value="$event && emit('update', $event)"
        >
          <v-radio
            v-for="option in orders"
            :key="option.value"
            :value="option.value"
            class="mb-3"
          >
            <template #label>
              <span>
                <span class="d-block text-body-1 font-weight-medium">{{
                  t(option.label)
                }}</span>
                <span class="d-block text-body-2">{{
                  t(option.description)
                }}</span>
              </span>
            </template>
          </v-radio>
        </v-radio-group>
      </v-expansion-panel-text>
    </v-expansion-panel>
  </v-expansion-panels>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { FeatureLoadOrder } from '@/domain'
  import {
    VExpansionPanel,
    VExpansionPanels,
    VExpansionPanelText,
    VExpansionPanelTitle,
  } from 'vuetify/components/VExpansionPanel'

  const props = defineProps<{
    projected: boolean
    order: FeatureLoadOrder
    saving: boolean
  }>()
  const emit = defineEmits<{ update: [order: FeatureLoadOrder] }>()
  const { t } = useI18n()
  const orders = computed(() =>
    props.projected
      ? ([
          {
            value: 'CONCURRENT',
            label: 'featureSlotsConcurrent',
            description: 'ttsProjectorConcurrent',
          },
          {
            value: 'SEQUENTIAL',
            label: 'ttsProjectorTogether',
            description: 'ttsProjectorTogetherDescription',
          },
        ] as const)
      : ([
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
        ] as const),
  )
  const selectedOrder = computed(() =>
    props.projected && props.order === 'ENCODERS_FIRST'
      ? 'SEQUENTIAL'
      : props.order,
  )
</script>

<template>
  <SideDrawer v-model:drawer="drawer">
    <template #content>
      <ChatLoadModel
        ref="modelEditor"
        :disabled="disabled"
        :allow-model-params="allowModelParams"
        :models="models"
        :active-model-id="selectedModelId"
        :read-model-params="catalog.readModelSettings"
        :save-model-params="catalog.saveRegisteredModelSettings"
        @model-selected="catalog.selectModel"
        @entry-saved="catalog.onEntrySaved"
        @params-saved="catalog.onParamsSaved"
        @entry-deleted="catalog.onEntryDeleted"
      >
        <template #actions>
          <FeatureSlotsDialog
            :models="models"
            :disabled="disabled"
            @slots-saved="emit('slots-saved', $event)"
            @summary-selected="summaryModelId = $event"
          />
          <ChatFlowDialog
            v-if="chatFlowAvailable"
            :models="chatModels"
            :disabled="disabled"
          />
        </template>
      </ChatLoadModel>
      <ChatSettings
        :key="selectedModelId ?? 'no-model'"
        v-model:settings="chatTextSettings"
        :disabled="loadingModelSettings || textDisabled"
      />
    </template>
  </SideDrawer>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { storeToRefs } from 'pinia'
  import { useModelCatalogStore } from '@/store/modelCatalogStore'
  import type { FeatureSlots } from '@/domain'
  import SideDrawer from '@/components/layout/SideDrawer.vue'
  import ChatSettings from './ChatSettings.vue'
  import ChatLoadModel from './ChatLoadModel.vue'
  import FeatureSlotsDialog from './FeatureSlotsDialog.vue'
  import ChatFlowDialog from './ChatFlowDialog.vue'

  const drawer = defineModel<boolean>({ required: true })
  defineProps<{
    disabled: boolean
    allowModelParams: boolean
    textDisabled: boolean
  }>()
  const emit = defineEmits<{ 'slots-saved': [slots: FeatureSlots] }>()

  const catalog = useModelCatalogStore()
  const {
    models,
    chatModels,
    selectedModelId,
    summaryModelId,
    chatFlowAvailable,
    chatTextSettings,
    loadingModelSettings,
  } = storeToRefs(catalog)
  const modelEditor = ref<InstanceType<typeof ChatLoadModel>>()
  defineExpose({
    openParameters: (id: number) => modelEditor.value?.openParameters(id),
  })
</script>

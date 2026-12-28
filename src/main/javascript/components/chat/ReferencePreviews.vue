<template>
  <div class="d-flex ga-2 overflow-x-auto pa-2">
    <div v-for="(refImage, index) in references" :key="index" class="preview">
      <img
        :src="refImage.url"
        :alt="refImage.name || t('referenceImage', { number: index + 1 })"
        :title="refImage.name"
      />
      <span v-if="!imageToImage">{{ referenceId(index) }}</span>
      <v-btn
        icon="mdi-close"
        size="x-small"
        density="compact"
        :disabled="disabled"
        :aria-label="
          t('removeReference', { name: refImage.name || referenceId(index) })
        "
        @click="emit('remove', index)"
      />
    </div>
  </div>
  <div
    v-if="transformer === 'FLUX_1' && references.length && !imageToImage"
    class="px-2 pb-1 text-caption"
  >
    {{ t('flux1ReferenceHint') }}
  </div>
  <div
    v-if="transformer === 'FLUX_2' && references.length > 6"
    class="px-2 pb-1 text-caption"
  >
    {{ t('fluxDevReferenceHint') }}
  </div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import { referenceId, type ReferenceImage } from '@/utils/image-mentions'
  import type { ModelPurpose } from '@/domain'
  defineProps<{
    references: ReferenceImage[]
    imageToImage: boolean
    transformer: ModelPurpose | null | undefined
    disabled: boolean
  }>()
  const emit = defineEmits<{ remove: [index: number] }>()
  const { t } = useI18n()
</script>

<style scoped>
  .preview {
    position: relative;
    flex: none;
    text-align: center;
    font-size: 0.75rem;
    font-weight: 500;
  }

  .preview img {
    display: block;
    width: 60px;
    height: 60px;
    margin-inline: auto;
    border-radius: 6px;
    object-fit: cover;
  }

  .preview .v-btn {
    position: absolute;
    top: -4px;
    right: -4px;
  }
</style>

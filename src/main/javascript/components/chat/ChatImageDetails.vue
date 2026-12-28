<template>
  <dl class="image-details" :aria-label="$t('imageDetailsTitle')">
    <div v-if="details?.prompt" class="full-width">
      <dt>{{ $t('imagePrompt') }}</dt>
      <dd class="prompt">{{ details.prompt }}</dd>
    </div>
    <div v-if="details?.originalPrompt" class="full-width">
      <dt>{{ $t('originalPrompt') }}</dt>
      <dd class="prompt">{{ details.originalPrompt }}</dd>
    </div>
    <div v-if="details?.negativePrompt" class="full-width">
      <dt>{{ $t('negativePrompt') }}</dt>
      <dd class="prompt">{{ details.negativePrompt }}</dd>
    </div>
    <div v-if="details?.model || family">
      <dt>{{ $t('fluxTransformer') }}</dt>
      <dd>
        {{ details?.model }}
        <span
          v-if="family && family !== details?.model"
          class="d-block text-caption text-medium-emphasis"
        >
          {{ family }}
        </span>
      </dd>
    </div>
    <div v-if="size">
      <dt>{{ $t('imageDimensions') }}</dt>
      <dd>{{ size.width }} × {{ size.height }} px</dd>
    </div>
    <template v-if="params">
      <div>
        <dt>{{ $t('fluxSteps') }}</dt>
        <dd>{{ params.steps }}</dd>
      </div>
      <div>
        <dt>{{ $t('fluxShift') }}</dt>
        <dd>{{ params.shift }}</dd>
      </div>
      <div>
        <dt>{{ $t('guidanceScale') }}</dt>
        <dd>{{ params.guidanceScale }}</dd>
      </div>
      <div v-if="initialImage">
        <dt>{{ $t('fluxStrength') }}</dt>
        <dd>{{ params.strength }}</dd>
      </div>
      <div>
        <dt>{{ $t('rngSeedTitle') }}</dt>
        <dd>{{ params.seed ?? $t('randomSeed') }}</dd>
      </div>
    </template>
    <div v-if="references?.length" class="full-width">
      <dt>{{ $t(initialImage ? 'initialImage' : 'referenceImages') }}</dt>
      <dd class="d-flex flex-wrap ga-2 mt-1">
        <figure v-for="(reference, index) in references" :key="index">
          <img
            class="reference-image rounded d-block"
            :src="referenceUrl(reference)"
            :alt="$t('referenceImage', { number: index + 1 })"
          />
          <figcaption v-if="!initialImage" class="text-caption text-center">
            {{ referenceId(index) }}
          </figcaption>
        </figure>
      </dd>
    </div>
  </dl>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ImageDetails } from '@/domain'
  import { IMAGE_STAGES, referenceUrl } from '@/types/image'
  import { referenceId } from '@/utils/image-mentions'

  const props = defineProps<{
    details: ImageDetails | undefined
    dimensions: { width: number; height: number } | undefined
    references: string[] | undefined
  }>()
  const { t } = useI18n()
  const params = computed(() => props.details?.params)
  const initialImage = computed(() => props.details?.imageToImage === true)
  const size = computed(() => props.dimensions ?? params.value)
  const family = computed(() => {
    const stage = IMAGE_STAGES.find(
      ({ purpose }) => purpose === props.details?.purpose,
    )
    return stage && t(stage.label)
  })
</script>

<style scoped>
  .image-details {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 12px;
    overflow-wrap: anywhere;
    font-variant-numeric: tabular-nums;
  }

  @container (width < 410px) {
    .image-details {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }
  }

  @container (width < 200px) {
    .image-details {
      grid-template-columns: 1fr;
    }
  }

  .full-width {
    grid-column: 1 / -1;
  }

  dt {
    color: rgb(var(--v-theme-on-surface), var(--v-medium-emphasis-opacity));
    font-size: 0.75rem;
  }

  .prompt {
    white-space: pre-wrap;
  }

  .reference-image {
    width: 72px;
    height: 72px;
    object-fit: contain;
    background: rgb(var(--v-theme-on-surface), 0.06);
  }
</style>

<template>
  <v-card class="chat-input">
    <div
      class="d-flex flex-wrap align-center"
      :class="{ 'scene-controls': scenePrompt }"
    >
      <v-tabs
        v-model="mode"
        height="36"
        color="primary"
        :disabled="disabled || reading"
      >
        <v-tab value="text" prepend-icon="mdi-message-text-outline">{{
          t('textMode')
        }}</v-tab>
        <v-tab
          v-if="transformer"
          value="image"
          prepend-icon="mdi-image-outline"
          :title="t('imageModeTitle')"
          >{{ t('imageMode') }}</v-tab
        >
      </v-tabs>
      <template v-if="image && transformer">
        <v-spacer />
        <v-btn-toggle
          v-if="!isFlux3(transformer)"
          v-model="imageToImage"
          class="attachment-mode"
          role="group"
          :aria-label="t('attachmentMode')"
          mandatory
          density="compact"
          variant="outlined"
          color="primary"
          :disabled="disabled || reading"
          @update:model-value="error = ''"
        >
          <v-btn
            :value="false"
            :aria-pressed="!imageToImage"
            :title="t('referenceModeHint')"
            >{{ t('referenceMode') }}</v-btn
          >
          <v-btn
            :value="true"
            :aria-pressed="imageToImage"
            :disabled="references.length > 1"
            :title="t('imageToImageHint')"
            >{{ t('imageToImage') }}</v-btn
          >
        </v-btn-toggle>
        <v-text-field
          v-if="supportsNegativePrompt(transformer)"
          v-model="negativePrompt"
          class="negative-prompt mx-2"
          :label="t('negativePrompt')"
          :disabled="disabled || reading"
          density="compact"
          variant="outlined"
          maxlength="65536"
          hide-details
          clearable
          @keydown="handleKeydown"
        />
        <input
          ref="picker"
          hidden
          type="file"
          accept="image/jpeg,image/png"
          :multiple="maxReferences > 1"
          @change="attach"
        />
        <v-btn
          variant="text"
          size="small"
          prepend-icon="mdi-paperclip"
          class="attach-image mr-1"
          :title="attachmentLabel"
          :aria-label="attachmentLabel"
          :disabled="disabled || references.length >= maxReferences"
          :loading="reading"
          @click="picker?.click()"
        >
          {{ references.length }}/{{ maxReferences }}
        </v-btn>
      </template>
      <v-btn
        v-if="scenePrompt"
        class="draw-scene ms-auto"
        color="primary"
        variant="text"
        prepend-icon="mdi-palette-outline"
        :disabled="disabled || reading || !transformer || !hasScene"
        @click="emit('draw-scene')"
      >
        {{ t('drawScene') }}
      </v-btn>
    </div>
    <div
      v-if="image && references.length"
      class="d-flex ga-2 overflow-x-auto pa-2"
    >
      <div v-for="(refImage, index) in references" :key="index" class="preview">
        <img :src="refImage.url" :alt="refImage.name" />
        <v-btn
          icon="mdi-close"
          size="x-small"
          density="compact"
          :disabled="disabled || reading"
          :aria-label="t('removeReference', { name: refImage.name })"
          @click="removeReference(index)"
        />
      </div>
    </div>
    <div
      v-if="
        image && transformer === 'FLUX_1' && references.length && !imageToImage
      "
      class="px-2 pb-1 text-caption"
    >
      {{ t('flux1ReferenceHint') }}
    </div>
    <div
      v-if="image && transformer === 'FLUX_2' && references.length > 6"
      class="px-2 pb-1 text-caption"
    >
      {{ t('fluxDevReferenceHint') }}
    </div>
    <v-alert
      v-if="image && error"
      type="warning"
      density="compact"
      variant="tonal"
      closable
      @click:close="error = ''"
      >{{ error }}</v-alert
    >
    <v-text-field
      ref="promptField"
      v-model="localInput"
      type="text"
      hide-details
      :placeholder="
        t(image ? 'imagePromptPlaceholder' : 'saySomethingPlaceholder')
      "
      :disabled="inputDisabled"
      @keydown="handleKeydown"
    >
      <template #prepend-inner>
        <v-progress-circular v-if="disabled" class="mr-2" indeterminate />
      </template>
    </v-text-field>
  </v-card>
</template>

<script setup lang="ts">
  import { computed, nextTick, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ImageDetails, ModelPurpose } from '@/domain'
  import type { ImageRequest } from '@/model'
  import {
    imageInputLimit,
    isFlux3,
    referenceUrl,
    supportsNegativePrompt,
  } from '@/types/image'

  const { t } = useI18n()
  const props = defineProps<{
    disabled: boolean
    chatUnavailable?: boolean
    scenePrompt?: boolean
    hasScene?: boolean
    transformer?: ModelPurpose | null
  }>()
  const imageToImage = ref(false)
  const maxReferences = computed(() =>
    imageToImage.value ? 1 : imageInputLimit(props.transformer),
  )
  const attachmentLabel = computed(() =>
    t(imageToImage.value ? 'attachInitialImage' : 'attachReferences'),
  )
  const limitMessage = computed(() =>
    maxReferences.value === 1
      ? t('singleImageOnly')
      : t('tooManyReferences', { limit: maxReferences.value }),
  )
  const negativePrompt = ref<string | null>('')
  const image = defineModel<boolean>('image', { default: false })
  const mode = computed({
    get: () => (image.value ? 'image' : 'text'),
    set: (value: string) => {
      image.value = value === 'image' && !!props.transformer
    },
  })
  const drafts = ref({ text: '', image: '' })
  const localInput = computed({
    get: () => (image.value ? drafts.value.image : drafts.value.text),
    set: (value: string) => {
      drafts.value[image.value ? 'image' : 'text'] = value
    },
  })
  const reading = ref(false)
  const promptField = ref<HTMLInputElement>()
  const picker = ref<HTMLInputElement>()
  const error = ref('')
  const references = ref<{ name: string; url: string }[]>([])
  const inputDisabled = computed(
    () =>
      props.disabled ||
      reading.value ||
      (image.value ? !props.transformer : props.chatUnavailable),
  )

  watch(
    () => props.transformer,
    () => {
      imageToImage.value = false
      references.value = []
      negativePrompt.value = ''
      error.value = ''
      if (!props.transformer) image.value = false
    },
  )

  const emit = defineEmits<{
    'draw-scene': []
    'send-message': [value: string | ImageRequest]
  }>()

  async function recreate(details: ImageDetails, inputs: string[] = []) {
    if (props.disabled || !props.transformer || reading.value) return
    image.value = true
    drafts.value.image = details.prompt
    imageToImage.value =
      !isFlux3(props.transformer) &&
      inputs.length === 1 &&
      details.imageToImage === true
    negativePrompt.value = supportsNegativePrompt(props.transformer)
      ? (details.negativePrompt ?? '')
      : ''
    references.value = inputs.map((base64, index) => ({
      name: t('referenceImage', { number: index + 1 }),
      url: referenceUrl(base64),
    }))
    error.value =
      references.value.length > maxReferences.value ? limitMessage.value : ''
    await nextTick()
    promptField.value?.focus()
  }

  defineExpose({ recreate, reading })

  function removeReference(index: number) {
    references.value.splice(index, 1)
    if (references.value.length <= maxReferences.value) error.value = ''
  }

  // Bound the pending turn so session storage can keep it across a reload.
  async function attach(event: Event) {
    const transformer = props.transformer
    const input = event.target as HTMLInputElement
    const files = Array.from(input.files ?? [])
    input.value = ''
    error.value = ''
    if (files.length + references.value.length > maxReferences.value) {
      error.value = limitMessage.value
      return
    }
    reading.value = true
    try {
      const batch = []
      for (const file of files) {
        if (
          !['image/png', 'image/jpeg'].includes(file.type) ||
          file.size > 32 * 1024 * 1024
        )
          throw new Error()
        const bitmap = await createImageBitmap(file)
        try {
          // Multi-image inputs share the VAE pixel budget and request size limit.
          const longest = files.length + references.value.length > 1 ? 512 : 768
          const scale = Math.min(
            1,
            longest / Math.max(bitmap.width, bitmap.height),
          )
          const canvas = document.createElement('canvas')
          canvas.width = Math.max(1, Math.round(bitmap.width * scale))
          canvas.height = Math.max(1, Math.round(bitmap.height * scale))
          const ctx = canvas.getContext('2d')!
          ctx.fillStyle = '#fff'
          ctx.fillRect(0, 0, canvas.width, canvas.height)
          ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
          batch.push({
            name: file.name,
            url: canvas.toDataURL('image/jpeg', 0.88),
          })
        } finally {
          bitmap.close()
        }
      }
      const next = [...references.value, ...batch]
      if (next.reduce((size, item) => size + item.url.length, 0) > 4000000)
        throw new Error()
      if (transformer === props.transformer) references.value = next
    } catch {
      error.value = t('invalidReference')
    } finally {
      reading.value = false
    }
  }

  function handleKeydown(event: KeyboardEvent) {
    if (inputDisabled.value || event.isComposing) return
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      const trimmed = localInput.value.trim()
      if (!trimmed) return
      if (image.value) {
        if (references.value.length > maxReferences.value) {
          error.value = limitMessage.value
          return
        }
        if (imageToImage.value && !references.value.length) {
          error.value = t('initialImageRequired')
          return
        }
        const request: ImageRequest = { prompt: trimmed }
        const negative = negativePrompt.value?.trim()
        if (negative && supportsNegativePrompt(props.transformer))
          request.negativePrompt = negative
        if (references.value.length) {
          request.references = references.value.map(({ url }) =>
            url.slice(url.indexOf(',') + 1),
          )
          if (!isFlux3(props.transformer))
            request.imageToImage = imageToImage.value
        }
        emit('send-message', request)
        negativePrompt.value = ''
        imageToImage.value = false
        references.value = []
      } else {
        emit('send-message', trimmed)
      }
      error.value = ''
      localInput.value = ''
    }
  }
</script>

<style scoped>
  .chat-input {
    container-type: inline-size;
    min-width: 0;
  }

  .chat-input :deep(.v-tabs) {
    min-width: 0;
  }

  .chat-input :deep(.v-tab) {
    min-width: auto;
    padding-inline: 12px;
  }

  .draw-scene {
    text-transform: none;
    letter-spacing: normal;
    padding-inline: 10px;
  }

  .attachment-mode {
    margin: 4px;
  }

  .attachment-mode .v-btn {
    font-size: 0.8125rem;
    text-transform: none;
    letter-spacing: normal;
    padding-inline: 10px;
  }

  /* Keep the action beside the tabs when image controls need another row. */
  @container (width < 920px) {
    .scene-controls :deep(.v-tabs),
    .draw-scene {
      order: -1;
    }

    .scene-controls::before {
      content: '';
      flex-basis: 100%;
    }
  }

  @container (width < 610px) {
    .attachment-mode {
      order: 2;
      flex: 1 1 100%;
    }

    .attachment-mode .v-btn {
      flex: 1;
      padding-inline: 4px;
    }
  }

  .negative-prompt {
    flex: 1 1 180px;
    max-width: 420px;
  }

  @container (width < 500px) {
    .negative-prompt {
      order: 1;
      flex-basis: 100%;
      max-width: none;
      margin-block: 4px;
    }
  }

  @container (width < 320px) {
    .chat-input :deep(.v-tab),
    .chat-input .attach-image {
      padding-inline: 7px;
      letter-spacing: normal;
    }
  }

  @container (width < 360px) {
    .scene-controls :deep(.v-tab [class~='v-btn__prepend']),
    .draw-scene :deep([class~='v-btn__prepend']) {
      display: none;
    }

    .scene-controls :deep(.v-tab),
    .draw-scene {
      padding-inline: 6px;
      letter-spacing: normal;
    }
  }

  @container (width < 270px) {
    .chat-input :deep(.v-tab [class~='v-btn__prepend']) {
      display: none;
    }
  }

  .preview {
    position: relative;
    flex: none;
  }

  .preview img {
    display: block;
    width: 60px;
    height: 60px;
    border-radius: 6px;
    object-fit: cover;
  }

  .preview .v-btn {
    position: absolute;
    top: -4px;
    right: -4px;
  }
</style>

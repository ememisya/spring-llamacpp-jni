<template>
  <section class="my-4">
    <h4 class="text-subtitle-2">{{ t('voiceSampleTitle') }}</h4>
    <p class="text-caption">{{ t('voiceSampleHint') }}</p>
    <p v-if="sample" class="mt-2 text-body-2 text-break">{{ sample.name }}</p>
    <div v-if="confirming" class="mt-2">
      <p>{{ t('removeVoiceSampleConfirm') }}</p>
      <v-btn
        variant="text"
        size="small"
        :disabled="busy"
        @click="confirming = false"
      >
        {{ t('closeButtonTitle') }}
      </v-btn>
      <v-btn
        color="error"
        variant="text"
        size="small"
        :loading="busy"
        :disabled="disabled || busy"
        @click="remove"
      >
        {{ t('deleteButtonTitle') }}
      </v-btn>
    </div>
    <div v-else class="d-flex flex-wrap align-center ga-2 mt-2">
      <input
        ref="fileInput"
        type="file"
        hidden
        accept=".wav,.mp3,audio/wav,audio/mpeg"
        @change="upload"
      />
      <v-btn
        variant="tonal"
        size="small"
        :loading="busy"
        :disabled="disabled || busy"
        @click="fileInput?.click()"
      >
        {{ t(sample ? 'replaceVoiceSample' : 'uploadVoiceSample') }}
      </v-btn>
      <template v-if="sample">
        <v-btn
          v-if="!preview"
          variant="text"
          size="small"
          :disabled="busy"
          @click="play"
        >
          {{ t('playAudioTitle') }}
        </v-btn>
        <v-btn
          variant="text"
          size="small"
          color="error"
          :disabled="disabled || busy"
          @click="confirming = true"
        >
          {{ t('removeVoiceSample') }}
        </v-btn>
      </template>
    </div>
    <audio
      v-if="preview"
      class="mt-2 w-100"
      controls
      autoplay
      :src="preview"
      :aria-label="t('voiceSampleTitle')"
    />
    <p v-if="error" class="text-error text-caption" role="alert">{{ error }}</p>
  </section>
</template>

<script setup lang="ts">
  import { onMounted, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import {
    deleteVoiceSample,
    getVoiceAudio,
    getVoiceSample,
    putVoiceSample,
  } from '@/api/voice-sample'
  import type { VoiceSample } from '@/domain'
  import { blobToDataUrl } from '@/utils/blob'
  import { getRequestErrorMessage } from '@/utils/request'

  const props = defineProps<{ modelId: number; disabled?: boolean }>()
  const { t } = useI18n()
  const fileInput = ref<HTMLInputElement>()
  const sample = ref<VoiceSample | null>(null)
  const preview = ref('')
  const busy = ref(false)
  const confirming = ref(false)
  const error = ref('')

  async function run(action: () => Promise<void>) {
    busy.value = true
    error.value = ''
    try {
      await action()
    } catch (cause) {
      error.value = getRequestErrorMessage(cause, t('voiceSampleFailed'))
    } finally {
      busy.value = false
    }
  }

  onMounted(() =>
    run(async () => {
      sample.value = (await getVoiceSample(props.modelId)) || null
    }),
  )

  function upload() {
    const input = fileInput.value
    const file = input?.files?.[0]
    if (!file || !input) return
    input.value = ''
    if (
      !file.size ||
      file.size > 10 * 1024 * 1024 ||
      !/\.(wav|mp3)$/i.test(file.name)
    ) {
      error.value = t('voiceSampleInvalid')
      return
    }
    void run(async () => {
      const audio = (await blobToDataUrl(file)).split(',')[1]!
      sample.value = await putVoiceSample(props.modelId, {
        name: file.name,
        audio,
      })
      preview.value = ''
    })
  }

  function play() {
    const current = sample.value
    if (!current) return
    void run(async () => {
      const audio = await getVoiceAudio(props.modelId)
      preview.value = `data:${current.mediaType};base64,${audio}`
    })
  }

  function remove() {
    void run(async () => {
      await deleteVoiceSample(props.modelId)
      confirming.value = false
      sample.value = null
      preview.value = ''
    })
  }
</script>

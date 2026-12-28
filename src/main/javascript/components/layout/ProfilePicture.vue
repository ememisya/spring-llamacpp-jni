<template>
  <div class="d-flex align-center ga-3">
    <v-avatar size="48" color="secondary" :aria-label="label">
      <img v-if="picture" :src="picture" :alt="label" width="48" height="48" />
      <v-icon v-else>{{ icon }}</v-icon>
    </v-avatar>
    <input
      ref="picker"
      type="file"
      hidden
      accept="image/jpeg,image/png,image/webp"
      @change="choose"
    />
    <v-btn
      variant="text"
      class="flex-grow-1 justify-start"
      :loading="busy"
      @click="picker?.click()"
      >{{ label }}</v-btn
    >
    <v-btn
      v-if="picture"
      icon="mdi-close"
      size="small"
      variant="text"
      :aria-label="t('removeAvatar', { label })"
      @click="picture = undefined"
    />
  </div>
  <div v-if="invalid" role="alert" class="text-error text-caption">
    {{ t('invalidAvatar') }}
  </div>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { useI18n } from 'vue-i18n'

  defineProps<{ label: string; icon: string }>()
  const picture = defineModel<string | undefined>()
  const { t } = useI18n()
  const picker = ref<HTMLInputElement>()
  const busy = ref(false)
  const invalid = ref(false)

  async function choose(event: Event) {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) return
    input.value = ''
    invalid.value = false
    if (
      !['image/png', 'image/jpeg', 'image/webp'].includes(file.type) ||
      file.size > 5 * 1024 * 1024
    ) {
      invalid.value = true
      return
    }
    busy.value = true
    const image = new Image()
    const source = URL.createObjectURL(file)
    try {
      image.src = source
      await image.decode()
      const size = Math.min(image.naturalWidth, image.naturalHeight)
      const canvas = document.createElement('canvas')
      canvas.width = canvas.height = 128
      const context = canvas.getContext('2d')
      if (!context || !size) throw new Error()
      context.fillStyle = '#ffffff'
      context.fillRect(0, 0, 128, 128)
      context.drawImage(
        image,
        (image.naturalWidth - size) / 2,
        (image.naturalHeight - size) / 2,
        size,
        size,
        0,
        0,
        128,
        128,
      )
      const url = canvas.toDataURL('image/jpeg', 0.85)
      if (!url.startsWith('data:image/jpeg;base64,') || url.length > 65536)
        throw new Error()
      picture.value = url
    } catch {
      invalid.value = true
    } finally {
      busy.value = false
      URL.revokeObjectURL(source)
    }
  }
</script>

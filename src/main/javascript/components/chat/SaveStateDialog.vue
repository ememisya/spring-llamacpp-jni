<template>
  <v-dialog
    v-model="saveOpen"
    max-width="460"
    :aria-label="t('saveStateTitle')"
  >
    <v-card>
      <v-form @submit.prevent="saveState">
        <v-card-title>{{ t('saveStateTitle') }}</v-card-title>
        <v-card-text>
          <v-text-field
            v-model="stateName"
            :label="t('stateNameOptional')"
            :maxlength="160"
            counter
            autofocus
          />
          <p class="text-body-2 mb-2">
            {{ t('currentTime') }}:
            <time class="text-no-wrap" :datetime="now.toISOString()">{{
              localTimestamp
            }}</time>
          </p>
          <p class="text-body-2">{{ t('saveStateHint') }}</p>
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn @click="saveOpen = false">{{ t('cancelButtonTitle') }}</v-btn>
          <v-btn
            type="submit"
            color="primary"
            variant="flat"
            :disabled="!!saveDisabled"
          >
            {{ t('saveStateTitle') }}
          </v-btn>
        </v-card-actions>
      </v-form>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue'
  import { useI18n } from 'vue-i18n'

  const saveOpen = defineModel<boolean>({ required: true })
  const options = defineProps<{ saveDisabled: boolean }>()
  const emit = defineEmits<{ 'save-state': [name?: string] }>()
  const { t } = useI18n()
  const stateName = ref('')
  const now = ref(new Date())
  const localTimestamp = computed(() => {
    const date = now.value
    return new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
      .toISOString()
      .slice(0, 19)
  })

  watch(
    saveOpen,
    (open, _, onCleanup) => {
      if (!open) return
      stateName.value = ''
      now.value = new Date()
      const clock = setInterval(() => {
        now.value = new Date()
      }, 1000)
      onCleanup(() => clearInterval(clock))
    },
    { immediate: true },
  )

  function saveState() {
    if (options.saveDisabled) return
    saveOpen.value = false
    emit('save-state', stateName.value.trim() || undefined)
  }
</script>

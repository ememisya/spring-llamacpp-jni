<template>
  <v-dialog
    v-model="loadOpen"
    max-width="1080"
    scrollable
    :aria-label="t('loadStateTitle')"
  >
    <v-card>
      <v-card-title class="d-flex align-center">
        {{ t('loadStateTitle') }}
        <v-spacer />
        <v-btn
          icon="mdi-close"
          :aria-label="t('closeButtonTitle')"
          variant="text"
          @click="closeLoad"
        />
      </v-card-title>
      <v-card-text class="pt-0 px-3 px-sm-6">
        <slot v-if="loadOpen" :close="closeLoad" />
      </v-card-text>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  const loadOpen = defineModel<boolean>({ required: true })
  const { t } = useI18n()
  function closeLoad() {
    loadOpen.value = false
  }
</script>

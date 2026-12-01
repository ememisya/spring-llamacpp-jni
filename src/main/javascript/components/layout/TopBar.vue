<template>
  <v-app-bar color="teal-darken-4" class="top-bar">
    <template #image>
      <v-img :gradient="currentGradient" />
    </template>
    <template #prepend>
      <v-app-bar-nav-icon
        data-drawer-toggle
        @click.stop="emit('toggle-drawer')"
      />
    </template>
    <v-app-bar-title>{{ $t('appTitle') }}</v-app-bar-title>
    <slot name="actions" />
  </v-app-bar>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { useTheme } from 'vuetify'

  const emit = defineEmits<{ 'toggle-drawer': [] }>()
  const theme = useTheme()

  const currentGradient = computed(() => {
    return theme.global.current.value.dark
      ? 'to top right, rgba(10, 30, 45, 0.9), rgba(20, 60, 55, 0.9)'
      : 'to top right, rgba(19, 84, 122, 0.8), rgba(128, 208, 199, 0.8)'
  })
</script>

<style scoped>
  .top-bar {
    align-content: normal;
  }
</style>

<template>
  <v-textarea
    :model-value="draft"
    :disabled="!!disabled"
    @update:model-value="draft = $event ?? ''"
    @change="commit"
  />
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue'

  const model = defineModel<string>({ required: true })
  const props = defineProps<{ disabled?: boolean }>()
  const draft = ref(model.value)

  watch(model, (value) => {
    draft.value = value
  })

  function commit() {
    if (!props.disabled) model.value = draft.value
  }
</script>

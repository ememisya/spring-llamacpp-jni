<template>
  <v-number-input
    :model-value="draft"
    :disabled="disabled"
    @update:model-value="updateDraft"
    @focus="focused = true"
    @change="commit"
    @blur="finishEditing"
  />
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue'

  const props = defineProps<{ modelValue: number; disabled?: boolean }>()
  const emit = defineEmits<{ (e: 'update:modelValue', value: number): void }>()
  const draft = ref<number | null>(props.modelValue)
  const focused = ref(false)
  let committed = props.modelValue

  watch(
    () => props.modelValue,
    (value) => {
      committed = value
      draft.value = value
    },
  )

  function updateDraft(value: number | null) {
    draft.value = value
    // The step controls can change the value without focusing the text field.
    if (!focused.value) commit()
  }

  function commit() {
    const value = draft.value
    if (
      props.disabled ||
      value === null ||
      !Number.isFinite(value) ||
      value === committed
    )
      return
    committed = value
    emit('update:modelValue', value)
  }

  function finishEditing() {
    focused.value = false
    if (draft.value === null) draft.value = committed
    commit()
  }
</script>

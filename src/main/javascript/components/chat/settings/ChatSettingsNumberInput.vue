<template>
  <v-number-input
    :model-value="draft"
    :clearable="!!clearable"
    :disabled="!!disabled"
    @update:model-value="updateDraft"
    @focus="focused = true"
    @change="commit"
    @blur="finishEditing"
    @click:clear="clearValue"
  />
</template>

<script setup lang="ts" generic="Value extends number | null">
  import { ref, watch } from 'vue'

  const props = defineProps<{
    modelValue: Value
    disabled?: boolean
    clearable?: boolean
  }>()
  const emit = defineEmits<{ (e: 'update:modelValue', value: Value): void }>()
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
      (value === null ? !props.clearable : !Number.isFinite(value)) ||
      value === committed
    )
      return
    committed = value as Value
    emit('update:modelValue', committed)
  }

  function finishEditing() {
    focused.value = false
    if (draft.value === null && !props.clearable) draft.value = committed
    commit()
  }

  function clearValue() {
    if (!props.clearable) return
    draft.value = null
    commit()
  }
</script>

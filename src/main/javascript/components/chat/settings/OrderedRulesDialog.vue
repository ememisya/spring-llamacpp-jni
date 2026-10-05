<template>
  <v-btn
    :size="prominent ? 'default' : 'small'"
    :variant="prominent ? 'tonal' : 'text'"
    :color="prominent ? 'primary' : undefined"
    :class="{ 'mt-3': prominent }"
    :block="!!prominent"
    type="button"
    :disabled="!!disabled || loading"
    @click="show"
  >
    {{ title }}
  </v-btn>
  <v-dialog
    v-model="open"
    persistent
    max-width="860"
    :content-props="{ 'data-drawer-overlay': '' }"
    scrollable
  >
    <v-card :title="title">
      <v-card-text>
        <v-progress-linear v-if="loading" indeterminate />
        <v-alert v-if="error" class="mb-4" type="error" density="compact">
          {{ error }}
        </v-alert>
        <template v-if="loaded">
          <slot name="help" />
          <div class="d-flex flex-column ga-3">
            <slot
              v-for="(item, index) in draft"
              :key="item.key"
              name="rule"
              :rule="item.rule"
              :position="index + 1"
              :total="draft.length"
              :disabled="!!disabled || saving"
              :update="(rule: Rule) => updateRule(index, rule)"
              :move="(direction: -1 | 1) => moveRule(index, direction)"
              :remove="() => removeRule(index)"
            />
          </div>
          <p v-if="!complete" class="text-caption mt-4">
            {{ t('incompleteRuleHint') }}
          </p>
          <v-btn
            class="mt-4"
            variant="tonal"
            type="button"
            prepend-icon="mdi-plus"
            :disabled="!!disabled || saving"
            @click="draft = [...draft, { key: nextKey++, rule: createRule() }]"
          >
            {{ t('chatFlowAddRule') }}
          </v-btn>
        </template>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn
          v-if="retry"
          type="button"
          :disabled="saving || !!disabled"
          @click="autosave"
        >
          {{ t('retryButtonTitle') }}
        </v-btn>
        <v-btn
          color="primary"
          type="button"
          :aria-busy="saving"
          :disabled="loading || (loaded && !complete)"
          @click="done"
        >
          {{ t('doneButtonTitle') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts" generic="Rule extends object">
  import { computed, ref, shallowRef } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { OrderedRules } from '@/model/ordered-rules'
  import { editRules, type PatchOperation } from '@/utils/json-patch'
  import { getRequestErrorMessage } from '@/utils/request'

  const props = defineProps<{
    title: string
    disabled?: boolean
    prominent?: boolean
    loadFailed: string
    saveFailed: string
    createRule: () => Rule
    isComplete: (rule: Rule) => boolean
    readRules: () => Promise<OrderedRules<Rule>>
    saveRules: (operations: PatchOperation[]) => Promise<OrderedRules<Rule>>
  }>()
  const { t } = useI18n()
  const open = ref(false)
  const loading = ref(false)
  const loaded = ref(false)
  const saving = ref(false)
  const error = ref('')
  const retry = ref(false)
  const draft = shallowRef<{ key: number; rule: Rule; saved?: Rule }[]>([])
  let persisted: Rule[] = []
  let nextKey = 0
  let closeAfterSave = false
  const complete = computed(() =>
    draft.value.every(({ rule }) => props.isComplete(rule)),
  )

  async function show() {
    open.value = true
    loaded.value = false
    loading.value = true
    retry.value = false
    closeAfterSave = false
    error.value = ''
    try {
      persisted = (await props.readRules()).rules
      draft.value = persisted.map((rule) => ({
        key: nextKey++,
        rule,
        saved: rule,
      }))
      loaded.value = true
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, props.loadFailed)
    } finally {
      loading.value = false
    }
  }

  function updateRule(index: number, rule: Rule) {
    if (saving.value) return
    draft.value = draft.value.map((item, current) =>
      current === index ? { ...item, rule } : item,
    )
    void autosave()
  }

  function moveRule(index: number, direction: -1 | 1) {
    if (saving.value) return
    const destination = index + direction
    if (destination < 0 || destination >= draft.value.length) return
    const ordered = [...draft.value]
    const [item] = ordered.splice(index, 1)
    if (!item) return
    ordered.splice(destination, 0, item)
    draft.value = ordered
    void autosave()
  }

  function removeRule(index: number) {
    if (saving.value) return
    draft.value = draft.value.filter((_, current) => current !== index)
    void autosave()
  }

  function done() {
    if (saving.value) closeAfterSave = true
    else open.value = false
  }

  async function autosave() {
    if (!loaded.value || saving.value || props.disabled) return
    const included = new Set<number>()
    const completeRules = draft.value.flatMap(({ key, rule, saved }) => {
      const value = props.isComplete(rule) ? rule : saved
      if (value === undefined) return []
      included.add(key)
      return [{ rule: value, ...(saved !== undefined && { previous: saved }) }]
    })
    if (
      JSON.stringify(completeRules.map(({ rule }) => rule)) ===
      JSON.stringify(persisted)
    ) {
      error.value = ''
      retry.value = false
      return
    }

    saving.value = true
    error.value = ''
    retry.value = false
    try {
      const { rules: savedRules } = await props.saveRules(
        editRules(persisted, completeRules),
      )
      if (savedRules.length !== included.size) {
        throw new Error(props.saveFailed)
      }
      persisted = savedRules
      let index = 0
      draft.value = draft.value.map((item) => {
        if (!included.has(item.key)) return item
        const saved = persisted[index++]
        if (saved === undefined) return item
        return props.isComplete(item.rule)
          ? { ...item, rule: saved, saved }
          : { ...item, saved }
      })
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, props.saveFailed)
      retry.value = true
    } finally {
      saving.value = false
      if (closeAfterSave && !retry.value) open.value = false
      closeAfterSave = false
    }
  }
</script>

<template>
  <v-text-field
    ref="field"
    v-bind="$attrs"
    :model-value="prompt"
    :disabled="!!disabled"
    :role="references.length ? 'combobox' : undefined"
    :aria-autocomplete="references.length ? 'list' : undefined"
    :aria-expanded="references.length ? open : undefined"
    :aria-controls="open ? listId : undefined"
    :aria-activedescendant="open ? optionId(active) : undefined"
    @update:model-value="prompt = $event ?? ''"
    @input="onInput"
    @keydown="onKeydown"
    @blur="close"
    @click="onClick"
  >
    <template v-if="$slots['prepend-inner']" #prepend-inner>
      <slot name="prepend-inner" />
    </template>
  </v-text-field>
  <v-overlay
    v-if="open && mention"
    :model-value="true"
    :target="mention.input"
    location-strategy="connected"
    location="top start"
    scroll-strategy="reposition"
    :offset="10"
    :scrim="false"
    :transition="false"
    @update:model-value="close"
  >
    <v-sheet
      :id="listId"
      role="listbox"
      :aria-label="$t('referenceImages')"
      class="reference-options"
      rounded="lg"
      elevation="8"
      @mousedown.prevent
    >
      <button
        v-for="(item, index) in choices"
        :id="optionId(index)"
        :key="item.id"
        type="button"
        role="option"
        tabindex="-1"
        :aria-selected="active === index"
        @pointermove="active = index"
        @click="insert(item.id)"
      >
        <img :src="item.url" alt="" />
        <span>
          <strong>{{ item.id }}</strong>
          <span class="d-block text-truncate text-medium-emphasis text-caption">
            {{ item.name || $t('referenceImage', { number: item.number }) }}
          </span>
        </span>
        <v-icon v-if="active === index" size="small"
          >mdi-keyboard-return</v-icon
        >
      </button>
    </v-sheet>
  </v-overlay>
</template>

<script setup lang="ts">
  import { computed, nextTick, ref, shallowRef, useId, watch } from 'vue'
  import { VOverlay } from 'vuetify/components/VOverlay'
  import {
    imageMentionAt,
    referenceId,
    type ReferenceImage,
  } from '@/utils/image-mentions'

  defineOptions({ inheritAttrs: false })
  const props = defineProps<{
    disabled?: boolean
    references: ReferenceImage[]
  }>()
  const prompt = defineModel<string>({ required: true })
  const emit = defineEmits<{ keydown: [event: KeyboardEvent] }>()
  const field = ref<HTMLInputElement>()
  defineExpose({ focus: () => field.value?.focus() })

  const listId = useId()
  const optionId = (index: number) => `${listId}-${index}`
  const active = ref(0)
  const mention = shallowRef<{
    input: HTMLInputElement
    start: number
    end: number
    query: string
  }>()
  const choices = computed(() => {
    if (!mention.value) return []
    const { query } = mention.value
    return props.references
      .map((item, index) => ({
        ...item,
        id: referenceId(index),
        number: index + 1,
      }))
      .filter(
        ({ id, name }) =>
          id.slice(1).startsWith(query) ||
          id === `@image${query}` ||
          name.toLowerCase().includes(query),
      )
  })
  const open = computed(() => choices.value.length > 0)

  function close() {
    mention.value = undefined
  }

  watch(
    [
      () => props.references,
      () => props.references.length,
      () => props.disabled,
    ],
    close,
  )

  function onClick(event: MouseEvent) {
    close()
    const input = event.target
    if (
      !props.references.length ||
      !(input instanceof HTMLInputElement) ||
      input.selectionStart == null ||
      input.selectionStart !== input.selectionEnd
    )
      return
    const range = imageMentionAt(input.value, input.selectionStart)
    if (!range) return
    active.value = 0
    mention.value = { input, ...range, query: '' }
  }

  function onInput(event: InputEvent) {
    close()
    if (props.disabled || !props.references.length || event.isComposing) return
    const input = event.target as HTMLInputElement
    const end = input.selectionStart
    if (end === null || end !== input.selectionEnd) return
    const match = /(?<![\p{L}\p{N}_@])@([\p{L}\p{N}_.-]*)$/u.exec(
      input.value.slice(0, end),
    )
    if (!match) return
    active.value = 0
    mention.value = {
      input,
      start: match.index,
      end,
      query: match[1]!.toLowerCase(),
    }
  }

  async function insert(id: string) {
    if (!mention.value) return
    const { input, start, end } = mention.value
    close()
    const suffix = input.value.slice(end)
    const token = /^[\s.,!?;:)\]}'"’”]/.test(suffix) ? id : id + ' '
    prompt.value = input.value.slice(0, start) + token + suffix
    await nextTick()
    input.focus()
    input.setSelectionRange(start + token.length, start + token.length)
  }

  function onKeydown(event: KeyboardEvent) {
    if (event.isComposing) return
    const count = choices.value.length
    if (
      count &&
      !event.shiftKey &&
      ['ArrowUp', 'ArrowDown', 'Enter', 'Tab', 'Escape'].includes(event.key)
    ) {
      event.preventDefault()
      event.stopPropagation()
      if (event.key === 'Escape') close()
      else if (event.key === 'Enter' || event.key === 'Tab') {
        void insert(choices.value[active.value]!.id)
      } else {
        const delta = event.key === 'ArrowUp' ? -1 : 1
        active.value = (active.value + count + delta) % count
        document
          .getElementById(optionId(active.value))
          ?.scrollIntoView({ block: 'nearest' })
      }
      return
    }
    if (['ArrowLeft', 'ArrowRight', 'Home', 'End', 'Tab'].includes(event.key))
      close()
    emit('keydown', event)
  }
</script>

<style scoped>
  .reference-options {
    width: min(310px, calc(100vw - 32px));
    max-height: min(300px, 42vh);
    overflow-y: auto;
    overscroll-behavior: contain;
    padding: 4px;
  }

  .reference-options button {
    display: grid;
    grid-template-columns: 48px minmax(0, 1fr) 20px;
    gap: 10px;
    align-items: center;
    width: 100%;
    padding: 6px;
    border-radius: 6px;
    text-align: start;
    font-size: 0.875rem;
  }

  .reference-options button[aria-selected='true'] {
    background: rgb(var(--v-theme-primary), 0.12);
    color: rgb(var(--v-theme-primary));
  }

  .reference-options img {
    width: 48px;
    height: 48px;
    object-fit: contain;
    border-radius: 4px;
    background: rgb(var(--v-theme-on-surface), 0.06);
  }
</style>

<template>
  <ChatBubble
    :role="message.role"
    :class="{ deleting }"
    @touchstart.passive="onTouchStart"
    @touchend.passive="onTouchEnd"
    @touchcancel="cancelSwipe"
  >
    <template v-if="audioClips.length || showSummaryMenu" #actions>
      <AudioTrackButton
        v-if="audioClips.length"
        class="bubble-action"
        :message-id="message.id ?? rowKey"
        :audio-clips="audioClips"
      />
      <MessageSummaryMenu
        v-if="showSummaryMenu"
        class="bubble-action"
        :summary="summary"
        :summaries="summaries"
        :disabled="summaryActionsDisabled"
        @update-summary="emit('update-summary', $event)"
        @select-summary="emit('select-summary', $event)"
      />
    </template>

    <div
      ref="editor"
      class="text-field"
      :class="{ 'empty-text-field': !hasContent }"
      :contenteditable="editable && (editing || !hasContent)"
      @paste="pastePlainText"
      @blur="commitContent"
      @click="startEditing"
    >
      <template v-for="part in textParts" :key="part.start">
        <ChatSentenceEmotion
          v-if="part.scores"
          :text="part.text"
          :scores="part.scores"
        />
        <template v-else>{{ part.text }}</template>
      </template>
    </div>

    <template v-if="editing">
      <hr />
      <GoEmotionClassifier
        v-if="message.role === 'assistant' && editingEmotion"
        :emotion="editingEmotion"
      />
      <v-row>
        <v-col class="text-right mt-2">
          <v-btn
            class="btn-chat float-left"
            variant="plain"
            size="small"
            @click="deleteMessage"
          >
            <v-icon>mdi-delete</v-icon> {{ $t('deleteButtonTitle') }}
          </v-btn>
          <v-btn
            variant="plain"
            class="btn-chat float-right"
            size="small"
            @click="finishEditing"
          >
            <v-icon>mdi-check-circle-outline</v-icon>
            {{ $t('doneButtonTitle') }}
          </v-btn>
        </v-col>
      </v-row>
    </template>
  </ChatBubble>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue'
  import type {
    ChatMessage,
    ChatMessageId,
    GoEmotionClassifier as EmotionScores,
  } from '@/types'
  import { useSwipeRight } from '@/composables/useSwipeRight'
  import { replyEmotionScores } from '@/utils/chat-flow'
  import AudioTrackButton from './AudioTrackButton.vue'
  import ChatBubble from './ChatBubble.vue'
  import ChatSentenceEmotion from './ChatSentenceEmotion.vue'
  import GoEmotionClassifier from './GoEmotionClassifier.vue'
  import MessageSummaryMenu from './MessageSummaryMenu.vue'
  import type { ChatSummary } from '@/utils/chat-summary'

  const props = defineProps<{
    message: ChatMessage
    rowKey: string
    editing: boolean
    summary: ChatSummary | undefined
    summaries: ChatSummary[]
    summaryActionsDisabled: boolean
  }>()

  const emit = defineEmits<{
    edit: [id: ChatMessageId]
    done: [id: ChatMessageId]
    delete: [id: ChatMessageId]
    save: [update: { id: ChatMessageId; content: string }]
    'update-summary': [update: { id: string; content: string }]
    'select-summary': [id: string | null]
  }>()

  const editor = ref<HTMLElement | null>(null)
  const deleting = ref(false)
  const showSummaryMenu = computed(
    () => props.message.role !== 'system' && props.summaries.length > 0,
  )
  const hasContent = computed(() => Boolean(props.message.content?.trim()))
  const editable = computed(() => props.message.id != null && !deleting.value)
  const editingEmotion = computed(() =>
    replyEmotionScores(props.message.sentenceEmotions, props.message.emotion),
  )
  const textParts = computed(() => {
    const { role, content, sentenceEmotions } = props.message
    const parts: { start: number; text: string; scores?: EmotionScores }[] = []
    if (props.editing || role !== 'assistant' || !sentenceEmotions?.length) {
      parts.push({ start: 0, text: hasContent.value ? content : '' })
      return parts
    }

    let offset = 0
    for (const { start, end, scores } of sentenceEmotions) {
      if (
        !Number.isInteger(start) ||
        !Number.isInteger(end) ||
        start < offset ||
        end <= start ||
        end > content.length ||
        !scores ||
        !Object.keys(scores).length
      ) {
        continue
      }
      if (start > offset) {
        parts.push({ start: offset, text: content.slice(offset, start) })
      }
      parts.push({ start, text: content.slice(start, end), scores })
      offset = end
    }
    if (offset < content.length) {
      parts.push({ start: offset, text: content.slice(offset) })
    }
    return parts
  })
  const audioClips = computed(() => props.message.audio ?? [])
  let deleteTimer: ReturnType<typeof setTimeout> | undefined

  const { onTouchStart, onTouchEnd, cancelSwipe } = useSwipeRight(deleteMessage)

  watch(() => props.message, cancelPendingInteraction)
  onBeforeUnmount(cancelPendingInteraction)

  function cancelPendingInteraction() {
    cancelSwipe()
    clearTimeout(deleteTimer)
    deleting.value = false
  }

  function startEditing() {
    const { id } = props.message
    if (id != null && editable.value) emit('edit', id)
  }

  function commitContent() {
    const { id, content } = props.message
    const edited = editor.value?.innerText
    if (
      id != null &&
      props.editing &&
      editable.value &&
      edited !== undefined &&
      edited !== content
    ) {
      emit('save', { id, content: edited })
    }
  }

  function finishEditing() {
    commitContent()
    const { id } = props.message
    if (id != null) emit('done', id)
  }

  function deleteMessage() {
    const { id } = props.message
    if (id == null || !editable.value) return
    deleting.value = true
    deleteTimer = setTimeout(() => {
      emit('delete', id)
      deleting.value = false
    }, 200)
  }

  function pastePlainText(event: ClipboardEvent) {
    event.preventDefault()
    const text = event.clipboardData?.getData('text/plain') ?? ''
    // Preserve the browser's undo history in the editable message.
    document.execCommand('insertText', false, text)
  }
</script>

<style scoped>
  .deleting {
    opacity: 0;
    transform: translateX(100%);
    transition:
      opacity 0.2s ease,
      transform 0.2s ease;
  }

  .btn-chat {
    max-width: 70px;
  }

  .text-field {
    padding: 5px;
  }

  .empty-text-field {
    min-width: 150px;
  }
</style>

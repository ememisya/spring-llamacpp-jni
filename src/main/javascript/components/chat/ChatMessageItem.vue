<template>
  <ChatBubble
    :role="message.role"
    :class="{ deleting }"
    @touchstart.passive="onTouchStart"
    @touchend.passive="onTouchEnd"
    @touchcancel="cancelSwipe"
  >
    <template v-if="audioClips.length" #actions>
      <AudioTrackButton
        class="float-right"
        :message-id="message.id ?? rowKey"
        :audio-clips="audioClips"
      />
    </template>

    <div
      ref="editor"
      class="text-field"
      :class="{ 'empty-text-field': !hasContent }"
      :contenteditable="editable && (editing || !hasContent)"
      @paste="pastePlainText"
      @click="startEditing"
      v-text="hasContent ? message.content : ''"
    ></div>

    <template v-if="editing">
      <hr />
      <GoEmotionClassifier
        v-if="message.role === 'assistant' && message.emotion"
        :emotion="message.emotion"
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
            @click="saveContent"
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
  import type { ChatMessage, ChatMessageId } from '@/types'
  import { useSwipeRight } from '@/composables/useSwipeRight'
  import AudioTrackButton from './AudioTrackButton.vue'
  import ChatBubble from './ChatBubble.vue'
  import GoEmotionClassifier from './GoEmotionClassifier.vue'

  const props = defineProps<{
    message: ChatMessage
    rowKey: string
    editing: boolean
  }>()

  const emit = defineEmits<{
    edit: [id: ChatMessageId]
    delete: [id: ChatMessageId]
    save: [update: { id: ChatMessageId; content: string }]
  }>()

  const editor = ref<HTMLElement | null>(null)
  const deleting = ref(false)
  const hasContent = computed(() => Boolean(props.message.content?.trim()))
  const editable = computed(() => props.message.id != null && !deleting.value)
  const audioClips = computed(() => {
    const audio = props.message.audio
    return Array.isArray(audio) ? audio : audio ? [audio] : []
  })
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

  function saveContent() {
    const { id } = props.message
    if (id != null && editable.value && editor.value) {
      emit('save', { id, content: editor.value.innerText })
    }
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

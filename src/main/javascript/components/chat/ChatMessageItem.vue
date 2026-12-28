<template>
  <ChatBubble
    :role="message.role"
    :flush="isImage"
    :class="{ deleting }"
    @touchstart.passive="onTouchStart"
    @touchend.passive="onTouchEnd"
    @touchcancel="cancelSwipe"
  >
    <template v-if="audioClips.length || isTextMessage" #actions>
      <AudioTrackButton
        v-if="audioClips.length"
        class="bubble-action"
        :message-id="message.id ?? rowKey"
        :audio-clips="audioClips"
        :user-message="message.role === 'user'"
      />
      <MessageSummaryMenu
        v-if="showSummaryMenu"
        class="bubble-action"
        :summary="summary"
        :summaries="summaries"
        :disabled="summaryActionsDisabled"
        @parameters="emit('parameters', $event)"
        @update-summary="emit('update-summary', $event)"
        @select-summary="emit('select-summary', $event)"
      />
      <v-btn
        v-if="isTextMessage"
        class="bubble-action"
        :icon="generatingAudio ? 'mdi-stop-circle-outline' : 'mdi-waveform'"
        size="x-small"
        density="compact"
        variant="text"
        :class="{ 'text-primary': generatingAudio }"
        :aria-label="$t(audioAction)"
        :title="$t(audioAction)"
        :disabled="
          !generatingAudio && (audioDisabled || !editable || !hasContent)
        "
        @click.stop="emit('generate-audio')"
      />
    </template>

    <template v-if="isImage" #image>
      <button
        ref="preview"
        type="button"
        class="image-preview"
        :aria-label="$t('imageDetailsTitle')"
        :aria-expanded="editing"
        @click="startEditing"
      >
        <img
          v-if="message.imagePng"
          class="generated-image"
          :src="`data:image/png;base64,${message.imagePng}`"
          :alt="message.imageDetails?.prompt || message.content"
          @load="imageLoaded"
        />
        <span v-else class="d-block pa-4">{{ $t('generatedImage') }}</span>
      </button>
    </template>
    <ChatTurnPreview
      v-if="audioPreview && !editing"
      :turn-id="audioPreview.turnId"
      :progress="audioPreview.progress"
      visible
      preview-ready
    />
    <div
      v-else-if="!isImage"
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

    <div v-if="editing" ref="controls" :class="{ 'image-editor': isImage }">
      <div v-if="isImage && message.role === 'assistant'" class="image-actions">
        <v-btn
          v-if="message.imagePng"
          :href="`data:image/png;base64,${message.imagePng}`"
          download="generated-image.png"
          variant="tonal"
          size="small"
        >
          <v-icon start class="d-none d-sm-inline-flex" icon="mdi-download" />
          {{ $t('downloadImage') }}
        </v-btn>
        <v-btn
          v-if="message.imageDetails?.prompt"
          variant="tonal"
          size="small"
          :disabled="!canRecreate"
          @click="emit('recreate')"
          >{{ $t('recreateImage') }}</v-btn
        >
        <v-btn
          v-if="imageModelId != null"
          variant="tonal"
          size="small"
          :disabled="summaryActionsDisabled"
          @click="emit('parameters', imageModelId)"
          >{{ $t('parameters') }}</v-btn
        >
      </div>
      <ChatImageDetails
        v-if="isImage"
        :details="message.imageDetails"
        :dimensions="dimensions"
        :references="message.imageReferences"
      />
      <hr v-else />
      <GoEmotionClassifier
        v-if="!isImage && message.role === 'assistant' && editingEmotion"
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
    </div>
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
  import { canSummarize, isImageMessage } from '@/types/chat-message'
  import { replyEmotionScores } from '@/utils/chat-flow'
  import AudioTrackButton from './AudioTrackButton.vue'
  import type { ChatTurnProgress } from '@/utils/chat-turn'
  import ChatTurnPreview from './ChatTurnPreview.vue'
  import ChatBubble from './ChatBubble.vue'
  import ChatImageDetails from './ChatImageDetails.vue'
  import ChatSentenceEmotion from './ChatSentenceEmotion.vue'
  import GoEmotionClassifier from './GoEmotionClassifier.vue'
  import MessageSummaryMenu from './MessageSummaryMenu.vue'
  import type { ChatSummary } from '@/utils/chat-summary'

  const props = defineProps<{
    message: ChatMessage
    rowKey: string
    editing: boolean
    canRecreate?: boolean
    audioPreview?: { turnId: string; progress: ChatTurnProgress } | null
    generatingAudio?: boolean
    audioDisabled?: boolean
    imageModelId: number | undefined
    summary: ChatSummary | undefined
    summaries: ChatSummary[]
    summaryActionsDisabled: boolean
  }>()

  const emit = defineEmits<{
    'image-loaded': [event: Event]
    recreate: []
    'generate-audio': []
    parameters: [id: number]
    edit: [id: ChatMessageId]
    done: [id: ChatMessageId]
    delete: [id: ChatMessageId]
    save: [update: { id: ChatMessageId; content: string }]
    'update-summary': [update: { id: string; content: string }]
    'select-summary': [id: string | null]
  }>()

  const preview = ref<HTMLButtonElement>()
  const controls = ref<HTMLElement>()
  const isImage = computed(() => isImageMessage(props.message))
  const dimensions = ref<{ width: number; height: number }>()
  const editor = ref<HTMLElement | null>(null)
  const deleting = ref(false)
  const isTextMessage = computed(() => canSummarize(props.message))
  const showSummaryMenu = computed(
    () => isTextMessage.value && props.summaries.length > 0,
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
  const audioClips = computed(() =>
    isImage.value ? [] : (props.message.audio ?? []),
  )
  const audioAction = computed(() =>
    props.generatingAudio
      ? 'stopMessageAudioGeneration'
      : audioClips.value.length
        ? 'recreateAudio'
        : 'createAudio',
  )
  let deleteTimer: ReturnType<typeof setTimeout> | undefined

  const { onTouchStart, onTouchEnd, cancelSwipe } = useSwipeRight(deleteMessage)

  watch(() => props.message, cancelPendingInteraction)
  watch(
    () => props.editing,
    (open) => {
      if (!isImage.value) return
      const target = open ? controls.value : preview.value
      target?.scrollIntoView({ block: open ? 'start' : 'nearest' })
    },
    { flush: 'post' },
  )
  onBeforeUnmount(cancelPendingInteraction)

  function imageLoaded(event: Event) {
    const image = event.target
    if (image instanceof HTMLImageElement && image.naturalWidth) {
      dimensions.value = {
        width: image.naturalWidth,
        height: image.naturalHeight,
      }
    }
    emit('image-loaded', event)
  }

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
  .image-preview,
  .image-editor {
    scroll-margin-top: calc(var(--v-layout-top, 0px) + 12px);
    scroll-margin-bottom: calc(var(--v-layout-bottom, 0px) + 12px);
  }

  .image-preview {
    display: block;
    width: 100%;
  }

  .image-editor {
    container-type: inline-size;
    min-width: min(320px, 100%);
    padding: 16px;
  }

  .image-actions:not(:empty) {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(6.5rem, 100%), 1fr));
    gap: 8px;
    margin-bottom: 16px;
  }

  .image-actions .v-btn {
    padding-inline: 4px;
    letter-spacing: normal;
  }

  .generated-image {
    display: block;
    margin-inline: auto;
    max-width: 100%;
    max-height: 62vh;
    object-fit: contain;
    cursor: pointer;
  }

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
    padding-block: 5px;
    overflow-wrap: anywhere;
  }

  .empty-text-field {
    min-width: 150px;
  }
</style>

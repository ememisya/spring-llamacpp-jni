<template>
  <div class="home-view">
    <TopBar @toggle-drawer="toggleDrawer">
      <template #actions>
        <ApplicationSettings
          :save-disabled="saveStateDisabled"
          :export-disabled="messages.length === 0 && summaries.length === 0"
          :import-disabled="importDisabled"
          @save-state="saveState"
          @clear-chat="clearChat"
          @manage-summaries="managingSummaries = true"
          @export-chat="downloadTranscript({ messages, summaries }, $event)"
          @import-chat="importChat"
        >
          <template #saved-states="{ close }">
            <ChatStateSelect
              :load-disabled="loadStateDisabled"
              @load-state="loadState($event, close)"
            />
          </template>
        </ApplicationSettings>
      </template>
    </TopBar>
    <ManageSummariesDialog
      v-model="managingSummaries"
      :disabled="preparingTurn || updatingState"
      @parameters="modelEditor?.openParameters($event)"
    />

    <ModelSettingsDrawer
      ref="modelEditor"
      v-model="drawer"
      :disabled="inputDisabled"
      :allow-model-params="
        isTyping && !preparingTurn && !savingState && catalogReady
      "
      :text-disabled="
        updatingState || preparingTurn || savingState || !catalogReady
      "
      @slots-saved="imageSlots = $event"
    />

    <ChatMessages
      ref="chatMessagesRef"
      :messages="messages"
      :editing="editing"
      :models="models"
      :can-recreate="!!transformer && !inputDisabled && !chatInput?.reading"
      :typing="isTyping"
      :audio-disabled="inputDisabled"
      :generating-audio-id="messageSpeech?.messageId ?? null"
      :audio-preview="audioPreview"
      :typing-turn-id="typingTurnId"
      :typing-progress="typingProgress"
      :summaries="summaries"
      :summary-actions-disabled="preparingTurn || updatingState"
      :typing-preview-ready="requestConfigured"
      @recreate-image="recreateImage"
      @generate-audio="generateMessageAudio"
      @model-parameters="modelEditor?.openParameters($event)"
      @update-summary="chat.updateSummary($event.id, $event.content)"
      @set-message-summary="chat.setMessageSummary"
      @edit-message="editMessage"
      @delete-message="deleteMessage"
      @update-message-content="updateMessageContent"
      @finish-editing-message="finishEditingMessage"
      @cancel-generation="cancelGeneration"
    />

    <BackendNotice
      :connection-error="connectionError"
      :request-pending="requestPending"
      :missing-model="catalogReady && chatModelId === null && !imageMode"
      @retry="retryConnection"
      @configure="drawer = true"
    />
    <EncoderLimitDialog
      v-if="encoderLimit"
      :encoder-limit="encoderLimit"
      @choose="encoderLimit.choose"
    />
    <SpeechMemoryDialog
      v-if="speechMemory"
      :speech-memory="speechMemory"
      @retry="speechMemory.retry"
      @cancel="cancelGeneration"
    />

    <BottomBar>
      <ChatBottom
        :messages-length="chatCount"
        :max-tokens="chatSettings.contextSize"
        :current-tokens="tokenCount ?? 0"
      >
        <template #prepend>
          <ChatInput
            ref="chatInput"
            v-model:image="imageMode"
            :transformer="transformer"
            :scene-prompt="scenePrompt"
            :has-scene="!!sceneMessages.length"
            :disabled="inputDisabled"
            :chat-unavailable="chatModelId === null"
            @send-message="sendMessage"
            @draw-scene="drawScene"
          />
        </template>
        <template #append>
          <div class="memory-reading" :title="t('backendRamTitle')">
            <div class="memory-label text-medium-emphasis">
              {{ t('backendRamUsage') }}
            </div>
            <div>{{ memoryUsage }}</div>
          </div>
        </template>
      </ChatBottom>
    </BottomBar>
  </div>
</template>

<script setup lang="ts">
  import {
    ref,
    nextTick,
    shallowRef,
    computed,
    reactive,
    watch,
    onMounted,
    onBeforeUnmount,
  } from 'vue'
  import { storeToRefs } from 'pinia'
  import { showSnackbar } from '@/composables/useSnackbar'
  import { useChatStore } from '@/store/chatStore'
  import { useModelCatalogStore } from '@/store/modelCatalogStore'
  import {
    canSummarize,
    type ChatFlowRules,
    type ChatMessage,
    type ChatMessageId,
    type ChatTranscript,
    DEFAULT_FEATURE_SLOT_OPTIONS,
    DEFAULT_SUMMARY_PARAMS,
    DEFAULT_TTS_PARAMS,
    type GoEmotionClassifier,
  } from '@/types'
  import type {
    ChatParams,
    FeatureSlots,
    ChatSentenceEmotion,
    StatePreferences,
    SummaryParams,
    TtsParams,
  } from '@/domain'
  import type {
    ChatRequest,
    SaveChatStateRequest,
    ImageRequest,
    ScenePromptRequest,
    SpeechModels,
    TtsClipRequest,
  } from '@/model'
  import { takeSessionDraft, useBrowserSync } from '@/composables/useSession'
  import { profile, restoreProfile } from '@/utils/workspace'
  import { useAppearance } from '@/composables/useAppearance'
  import { waitForConfigurationWrites } from '@/utils/api-transport'
  import { useI18n } from 'vue-i18n'
  const { t, locale } = useI18n()

  import BackendNotice from '@/components/chat/BackendNotice.vue'
  import EncoderLimitDialog from '@/components/chat/EncoderLimitDialog.vue'
  import SpeechMemoryDialog from '@/components/chat/SpeechMemoryDialog.vue'
  import {
    useInferenceDialogs,
    type MessageSpeech,
    type SpeechTask,
  } from '@/composables/useInferenceDialogs'
  import TopBar from '@/components/layout/TopBar.vue'
  import ApplicationSettings from '@/components/layout/ApplicationSettings.vue'
  import BottomBar from '@/components/layout/BottomBar.vue'
  import ModelSettingsDrawer from '@/components/chat/settings/ModelSettingsDrawer.vue'
  import ManageSummariesDialog from '@/components/chat/settings/ManageSummariesDialog.vue'

  import ChatBottom from '@/components/chat/ChatBottom.vue'
  import ChatInput from '@/components/chat/ChatInput.vue'
  import ChatMessages from '@/components/chat/ChatMessages.vue'
  import ChatStateSelect from '@/components/chat/ChatStateSelect.vue'

  import { cancelTurn, deleteTurn, postTokenCount } from '@/api/chat'
  import { downloadTranscript } from '@/utils/transcript-download'
  import { readTranscript } from '@/utils/transcript-import'
  import {
    getEncoderContextLimit,
    encodeChatInput,
    classifyEmotion,
    synthesizeSpeechClip,
    synthesizeSpeechStream,
    completeChat,
    summarizeChat,
    type ChatTurnStep,
  } from '@/utils/chat-inference'
  import {
    chatPrompt,
    describeSummaries,
    summariesByMessage,
    summaryPrefix,
    summaryPrompt,
  } from '@/utils/chat-summary'
  import { postChatState, postRestore } from '@/api/chat-state'
  import { getChatFlow } from '@/api/chat-flow'
  import { subscribeToMemoryUsage } from '@/utils/memory-usage'
  import { scrollToBottom, useAudio } from '@/composables'
  import {
    createChatTurn,
    createImageTurn,
    type ImageTurn,
    type PendingTurn,
    readChatTurn,
    saveChatTurn,
    type ChatTurn,
    type ChatTurnFeatures,
    type ChatTurnProgress,
  } from '@/utils/chat-turn'
  import { generateImageTurn, imageProgress } from '@/utils/image-turn'
  import { cacheMessageMedia } from '@/plugins/message-media'
  import { getTtsDescriptionRules, postLoad } from '@/api/model-entry'
  import { availableTransformer, TRANSFORMERS } from '@/types/image'
  import { getFeatureSlots } from '@/api/feature-slots'
  import { createUuid } from '@/utils/uuid'
  import { blobToDataUrl } from '@/utils/blob'
  import { renderSpeechClips } from '@/utils/speech-clips'
  import {
    findChatFlowTarget,
    findTtsDescription,
    replyEmotionScores,
  } from '@/utils/chat-flow'
  import {
    getRequestErrorMessage,
    getModelMemoryFailure,
    isBackendUnavailable,
    isChatTurnInterrupted,
    isModelMemoryFailure,
    isRequestTimeout,
  } from '@/utils/request'
  import { configureRequest } from '@/utils/frontend-config'
  import { formatMemoryUsage } from '@/utils/memory'
  import {
    speechEngine,
    speechEngines,
    planSpeechClips,
    prepareSpeechSentences,
    type SpeechClip,
    type SpeechEngine,
  } from '@/utils/speech'
  import { splitSentences } from '@/utils/sentences'
  import { decodeSpeechAudio } from '@/utils/speech-audio'

  interface AssistantReplyFeatures {
    audio: string[] | undefined
    emotion: GoEmotionClassifier | undefined
    sentenceEmotions: ChatSentenceEmotion[] | undefined
    nextModelId: number | null
    warnings: string[]
  }

  const modelEditor = ref<InstanceType<typeof ModelSettingsDrawer>>()
  const chatInput = ref<InstanceType<typeof ChatInput>>()
  const chatMessagesRef = ref<{
    playMessageAudio: (
      messageId: ChatMessageId,
      audioData: string[],
    ) => Promise<boolean>
  } | null>(null)
  const { playBeep, stopMessageAudio, audioVolume } = useAudio()
  const { isDarkTheme, isPrimaryLocale } = useAppearance()

  // Store
  const chat = useChatStore()
  const catalog = useModelCatalogStore()

  // UI state
  const editing = ref<ChatMessageId[]>([])
  const drawer = ref(false)
  const activeTurn = shallowRef(readChatTurn())
  const audioPreview = shallowRef<{
    turnId: string
    progress: ChatTurnProgress
  } | null>(null)
  const messageSpeech = shallowRef<MessageSpeech | null>(null)
  const imageMode = ref(false)
  const typingTurnId = computed(() => activeTurn.value?.id ?? null)
  const isTyping = computed(() => activeTurn.value !== null)
  const replyProgress = ref<ChatTurnProgress | null>(null)
  const typingProgress = computed<ChatTurnProgress | null>(
    () =>
      replyProgress.value ??
      (activeTurn.value?.image ? imageProgress(activeTurn.value) : null),
  )
  const preparingTurn = ref(false)
  const requestConfigured = ref(false)
  const turnAbort = new AbortController()
  let runningTurn: AbortController | undefined
  const {
    encoderLimit,
    speechMemory,
    chooseEncoderInput,
    lowerSpeechConcurrency,
  } = useInferenceDialogs()
  let stopMemoryUpdates: (() => void) | undefined
  let reconnectTimer: ReturnType<typeof setTimeout> | undefined
  let reconnectAttempts = 0
  let connecting = false
  let backendServerId: string | undefined
  onBeforeUnmount(() => {
    window.removeEventListener('pagehide', abortTurnOnPageHide)
    cancelReconnect()
    turnAbort.abort()
    stopMemoryUpdates?.()
  })
  const updatingState = ref(false)
  const savingState = ref(false)

  const tokenCount = ref<number | null>(0)
  const memoryBytes = ref<number | null>(null)
  const memoryUsage = computed(() =>
    memoryBytes.value === null
      ? '—'
      : formatMemoryUsage(memoryBytes.value, locale.value),
  )
  const {
    models,
    chatModels,
    registeredBertId,
    chatFlowAvailable,
    selectedModelId,
    summaryModelId,
    chatModelId,
    chatSettings,
    modelSettings,
  } = storeToRefs(catalog)
  const { readModelSettings, loadCatalog, applyModelSettings, waitForSaves } =
    catalog

  // Derived state
  const { messages, summaries, chatCount, requestPending } = storeToRefs(chat)
  const catalogReady = ref(false)
  let initialBrowser = takeSessionDraft()
  const inputDisabled = computed(
    () => requestPending.value || savingState.value || !catalogReady.value,
  )
  const importDisabled = computed(
    () => requestPending.value || savingState.value || isTyping.value,
  )
  let slotsRevision = 0
  const imageSlots = ref<FeatureSlots | null>(null)

  const transformer = computed(() =>
    availableTransformer(models.value, imageSlots.value),
  )
  const scenePrompt = computed(() =>
    models.value.some(
      ({ id, purpose }) =>
        purpose === 'SCENE_PROMPT' &&
        id === imageSlots.value?.scenePromptModelId,
    ),
  )
  const sceneMessages = computed(() =>
    scenePrompt.value
      ? chatPrompt(
          '',
          messages.value,
          summaries.value,
          summaryParams.value.role,
        ).filter(({ content }) => content.trim())
      : [],
  )
  watch(
    () =>
      models.value
        .filter(
          ({ purpose }) =>
            purpose.startsWith('FLUX') || purpose === 'SCENE_PROMPT',
        )
        .map(({ id, purpose, path }) => [id, purpose, path].join(':'))
        .join('|'),
    async (_, __, onCleanup) => {
      if (updatingState.value) return
      const revision = slotsRevision
      if (
        !models.value.some(
          ({ purpose }) =>
            TRANSFORMERS.includes(purpose) || purpose === 'SCENE_PROMPT',
        )
      ) {
        imageSlots.value = null
        return
      }
      let current = true
      onCleanup(() => {
        current = false
      })
      const slots = await getFeatureSlots().catch(() => null)
      if (current && revision === slotsRevision) imageSlots.value = slots
    },
  )

  const loadStateDisabled = computed(
    () =>
      requestPending.value ||
      savingState.value ||
      !catalogReady.value ||
      !!chatInput.value?.reading,
  )
  const saveStateDisabled = computed(
    () =>
      !!chatInput.value?.reading ||
      savingState.value ||
      !catalogReady.value ||
      (requestPending.value && !isTyping.value),
  )
  const connectionError = ref('')
  const managingSummaries = ref(false)
  const summaryParams = computed(
    () =>
      models.value.find(({ id }) => id === summaryModelId.value)
        ?.summaryParams ?? DEFAULT_SUMMARY_PARAMS,
  )
  watch(
    () =>
      models.value.find(({ id }) => id === chat.summaryPause?.modelId)
        ?.summaryParams?.triggerPercent,
    (threshold) => {
      const pause = chat.summaryPause
      if (
        pause &&
        threshold !== undefined &&
        pause.triggerPercent !== threshold
      ) {
        chat.summaryPause = null
      }
    },
  )
  const prompt = computed(() => conversationMessages())
  const contextModel = computed(() =>
    chatModels.value.find(({ id }) => id === chatModelId.value),
  )

  onMounted(() => {
    window.addEventListener('pagehide', abortTurnOnPageHide)
    return connectBackend()
  })
  watch(
    [catalogReady, contextModel, prompt],
    async ([ready, model, messages], _, onCleanup) => {
      if (!ready || !model || !messages.some(({ content }) => content.trim())) {
        tokenCount.value = 0
        return
      }
      const controller = new AbortController()
      onCleanup(() => controller.abort())
      try {
        const count = await postTokenCount(
          constructRequest(model.id, messages),
          { signal: controller.signal },
        )
        if (!controller.signal.aborted) tokenCount.value = count
      } catch {
        if (!controller.signal.aborted) tokenCount.value = null
      }
    },
  )

  function abortTurnOnPageHide(event: PageTransitionEvent) {
    if (!event.persisted) {
      cancelReconnect()
      turnAbort.abort()
    }
  }

  function cancelReconnect() {
    clearTimeout(reconnectTimer)
    reconnectTimer = undefined
  }

  function canReconnectTurn(error: unknown): boolean {
    return isBackendUnavailable(error) || isRequestTimeout(error)
  }

  function interruptsTurn(error: unknown): boolean {
    return isChatTurnInterrupted(error) || canReconnectTurn(error)
  }

  function retryConnection() {
    reconnectAttempts = 0
    return connectBackend()
  }

  function cancelInterruptedTurn() {
    setActiveTurn(null)
    showSnackbar(t('chatTurnInterrupted'), 'warning', 5000)
  }

  async function connectBackend() {
    if (turnAbort.signal.aborted || connecting) return
    connecting = true
    cancelReconnect()
    const previousId = selectedModelId.value
    requestConfigured.value = false
    chat.requestPending = true
    try {
      backendServerId = await configureRequest()
      turnAbort.signal.throwIfAborted()
      if (activeTurn.value && activeTurn.value.serverId !== backendServerId) {
        cancelInterruptedTurn()
      }
      requestConfigured.value = true
      await loadCatalog(previousId, turnAbort.signal)
      // An imported chat can introduce summaries after the initial connection.
      if (models.value.some(({ purpose }) => purpose === 'SUMMARY')) {
        summaryModelId.value = await getFeatureSlots({
          signal: turnAbort.signal,
        })
          .then(({ summaryModelId }) => summaryModelId)
          .catch(() => null)
      }
      turnAbort.signal.throwIfAborted()
      if (initialBrowser) {
        const saved = initialBrowser
        if (saved.preferences.imageMode || saved.draftReferences.length) {
          slotsRevision++
          imageSlots.value = await getFeatureSlots({ signal: turnAbort.signal })
        }
        await applyPreferences(saved.preferences, saved.draftReferences)
        initialBrowser = undefined
      }
      connectionError.value = ''
      catalogReady.value = true
      stopMemoryUpdates?.()
      stopMemoryUpdates = subscribeToMemoryUsage((bytes) => {
        memoryBytes.value = bytes
      })
    } catch (error: unknown) {
      if (turnAbort.signal.aborted) return
      showConnectionError(error)
      return
    } finally {
      connecting = false
      if (!turnAbort.signal.aborted) {
        chat.requestPending = false
      }
    }
    if (activeTurn.value && !turnAbort.signal.aborted)
      await doChatFlow(activeTurn.value)
  }

  function showConnectionError(error: unknown) {
    catalogReady.value = false
    stopMemoryUpdates?.()
    memoryBytes.value = null
    const retryable = canReconnectTurn(error)
    connectionError.value = retryable
      ? t('backendUnavailableMessage')
      : getRequestErrorMessage(error, t('loadModelSettingsFailed'))
    if (retryable && activeTurn.value && reconnectAttempts < 3) {
      cancelReconnect()
      reconnectTimer = setTimeout(() => {
        reconnectAttempts++
        void connectBackend()
      }, 5000)
    }
  }

  function conversationMessages(
    role = summaryParams.value.role,
  ): ChatRequest['messages'] {
    return chatPrompt(
      modelSettings.value.systemMessage,
      messages.value,
      summaries.value,
      role,
    )
  }

  function constructRequest(
    modelEntryId = selectedModelId.value,
    prompt = conversationMessages(),
  ): ChatRequest {
    return { chatParams: chatSettings.value, modelEntryId, messages: prompt }
  }

  // Drawer
  function toggleDrawer() {
    drawer.value = !drawer.value
  }

  // Chat message operations
  function setActiveTurn(turn: PendingTurn | null) {
    reconnectAttempts = 0
    saveChatTurn(turn)
    activeTurn.value = turn
    if (!turn) {
      cancelReconnect()
      replyProgress.value = null
    }
  }

  function cancelGeneration() {
    if (messageSpeech.value) {
      messageSpeech.value.controller.abort()
      return
    }
    const turn = activeTurn.value
    if (!turn) return
    runningTurn?.abort()
    runningTurn = undefined
    setActiveTurn(null)
    preparingTurn.value = false
    if (!connecting) chat.requestPending = false
    void cancelTurn(turn.id, turn.serverId).catch((error: unknown) => {
      if (isChatTurnInterrupted(error)) return
      showSnackbar(
        getRequestErrorMessage(error, t('cancelGenerationFailed')),
        'warning',
        5000,
      )
    })
  }

  function drawScene() {
    return sendMessage({
      messages: sceneMessages.value,
      chatModelSystemMessage:
        chatModelId.value === null ? null : modelSettings.value.systemMessage,
    })
  }

  async function sendMessage(
    input: string | ImageRequest | ScenePromptRequest,
  ) {
    const modelId = chatModelId.value
    if (
      requestPending.value ||
      savingState.value ||
      !catalogReady.value ||
      !backendServerId
    )
      return
    const turn =
      typeof input !== 'string'
        ? createImageTurn(
            backendServerId,
            input,
            models.value.find(({ id }) => id === imageSlots.value?.fluxModelId),
          )
        : modelId === null
          ? null
          : createChatTurn(backendServerId, modelId, input)
    if (!turn) return
    setActiveTurn(turn)
    await doChatFlow(turn)
  }

  function editMessage(id: ChatMessageId) {
    if (!editing.value.includes(id)) editing.value.push(id)
  }

  function updateMessageContent({
    id,
    content,
  }: {
    id: ChatMessageId
    content: string
  }) {
    if (
      messageSpeech.value?.messageId === id &&
      messages.value.find((message) => message.id === id)?.content !== content
    ) {
      cancelGeneration()
    }
    chat.updateMessage(id, content)
  }

  function recreateImage(message: ChatMessage) {
    if (!message.imageDetails || !transformer.value || inputDisabled.value)
      return
    void chatInput.value?.recreate(
      message.imageDetails,
      message.imageReferences,
    )
    if (message.id != null) finishEditingMessage(message.id)
  }

  function finishEditingMessage(id: ChatMessageId) {
    editing.value = editing.value.filter((editingId) => editingId !== id)
  }

  function deleteMessage(id: ChatMessageId) {
    if (messageSpeech.value?.messageId === id) cancelGeneration()
    stopMessageAudio(id)
    chat.deleteMessage(id)
    finishEditingMessage(id)
  }

  function capturePreferences(
    draft:
      ReturnType<InstanceType<typeof ChatInput>['captureDraft']> | undefined,
  ): StatePreferences {
    return {
      ...profile.value,
      locale: locale.value,
      theme: isDarkTheme.value ? 'dark' : 'light',
      audioVolume: audioVolume.value,
      pausedModelId: chat.summaryPause?.modelId ?? null,
      pausedTriggerPercent: chat.summaryPause?.triggerPercent ?? null,
      imageMode: imageMode.value,
      imageToImage: draft?.imageToImage ?? false,
      textDraft: draft?.textDraft ?? '',
      imageDraft: draft?.imageDraft ?? '',
      negativePrompt: draft?.negativePrompt ?? '',
    }
  }

  async function applyPreferences(
    preferences: SaveChatStateRequest['preferences'],
    references: SaveChatStateRequest['draftReferences'],
  ) {
    restoreProfile(preferences)
    if (preferences) {
      isDarkTheme.value = preferences.theme === 'dark'
      isPrimaryLocale.value = preferences.locale === 'tr'
      audioVolume.value = preferences.audioVolume
      const { pausedModelId, pausedTriggerPercent } = preferences
      if (pausedModelId != null && pausedTriggerPercent != null) {
        chat.summaryPause = {
          modelId: pausedModelId,
          triggerPercent: pausedTriggerPercent,
        }
      }
    }
    imageMode.value = !!transformer.value && !!preferences?.imageMode
    // Let the restored transformer reset its inputs before applying the saved draft.
    await nextTick()
    chatInput.value?.restoreDraft?.(preferences, references)
  }

  useBrowserSync(() => {
    if (!catalogReady.value || updatingState.value) return
    const draft = chatInput.value?.captureDraft?.()
    return {
      pending: activeTurn.value,
      messages: messages.value,
      summaries: summaries.value,
      summaryPause: chat.summaryPause,
      modelSettings: modelSettings.value,
      selectedModelId: selectedModelId.value,
      preferences: capturePreferences(draft),
      draftReferences: draft?.references ?? [],
    }
  })

  async function loadState(id: number, close: () => void) {
    if (loadStateDisabled.value) return
    updatingState.value = true
    chat.requestPending = true
    try {
      await Promise.all([waitForSaves(), waitForConfigurationWrites()])
      const data = await postRestore(id)
      stopMessageAudio()
      slotsRevision++
      catalog.restoreCatalog(data)
      imageSlots.value = data.configuration.featureSlots
      chat.restoreTranscript(data.messages, data.summaries)
      await applyPreferences(data.preferences, data.draftReferences)
      close()
      editing.value = []
      showSnackbar(t('loadedStateMessage'), 'success', 2500)
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('loadStateFailed')),
        'warning',
        3500,
      )
    } finally {
      updatingState.value = false
      chat.requestPending = false
    }
  }

  async function saveState(name?: string) {
    if (saveStateDisabled.value) return
    savingState.value = true
    const settings = modelSettings.value
    const system = { role: 'system' as const, content: settings.systemMessage }
    const draft = chatInput.value?.captureDraft?.()
    const request: SaveChatStateRequest = {
      name: name ?? null,
      preferences: capturePreferences(draft),
      draftReferences: draft?.references ?? [],
      chatParams: settings,
      modelEntryId: selectedModelId.value,
      messages: [
        system,
        ...messages.value.map(
          ({
            role,
            content,
            audio,
            imagePng,
            imageDetails,
            imageReferences,
            emotion,
            sentenceEmotions,
          }: ChatMessage) => ({
            role,
            content,
            ...(audio?.length && { audio }),
            ...(imagePng && { imagePng }),
            ...(imageDetails && { imageDetails }),
            ...(imageReferences?.length && { imageReferences }),
            ...(emotion && { emotion }),
            ...(sentenceEmotions && { sentenceEmotions }),
          }),
        ),
      ],
      ...(summaries.value.length && {
        summaries: describeSummaries(
          [system, ...messages.value],
          summaries.value,
        ),
      }),
    }
    try {
      await Promise.all([waitForSaves(), waitForConfigurationWrites()])
      await postChatState(request)
      showSnackbar(t('savedStateMessage'), 'success', 2500)
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('saveStateFailed')),
        'warning',
        3500,
      )
    } finally {
      savingState.value = false
    }
  }

  function replaceChat(transcript: ChatTranscript) {
    stopMessageAudio()
    chat.replaceTranscript(transcript)
    editing.value = []
  }

  async function importChat(file: File) {
    if (importDisabled.value) return
    updatingState.value = true
    chat.requestPending = true
    try {
      const imported = await readTranscript(file)
      if (turnAbort.signal.aborted) return
      replaceChat(imported)
      showSnackbar(t('importedChatMessage'), 'success', 2500)
    } catch {
      showSnackbar(t('importChatFailed'), 'warning', 5000)
    } finally {
      updatingState.value = false
      chat.requestPending = false
    }
  }

  function clearChat() {
    if (requestPending.value || savingState.value) return
    cancelGeneration()
    replaceChat({ messages: [], summaries: [] })
    showSnackbar(t('clearedStateMessage'), 'success', 2500)
  }

  async function addAssistantMessage(
    id: ChatMessageId,
    content: string,
    signal: AbortSignal,
    { emotion, sentenceEmotions, audio }: AssistantReplyFeatures,
  ) {
    const message: ChatMessage = { id, role: 'assistant', content }
    if (emotion) message.emotion = emotion
    if (sentenceEmotions?.length) message.sentenceEmotions = sentenceEmotions
    if (audio) {
      await cacheMessageMedia(id, audio)
      message.audio = audio
    }
    signal.throwIfAborted()
    chat.addMessage(message)

    if (audio) playGeneratedAudio(id, audio)
  }

  function playGeneratedAudio(id: ChatMessageId, audio: string[]) {
    void chatMessagesRef.value?.playMessageAudio(id, audio).then((started) => {
      if (!started) showSnackbar(t('playAudioFailed'), 'warning', 2500)
    })
  }

  async function generateMessageAudio(message: ChatMessage) {
    const { id, content } = message
    if (id == null) return
    if (messageSpeech.value?.messageId === id) {
      cancelGeneration()
      return
    }
    if (
      inputDisabled.value ||
      isTyping.value ||
      !backendServerId ||
      !canSummarize(message) ||
      !content.trim() ||
      turnAbort.signal.aborted
    )
      return

    const controller = new AbortController()
    const task: MessageSpeech = { messageId: id, controller }
    const { signal } = controller
    const step = { id: createUuid(), serverId: backendServerId, signal }
    const abort = () => controller.abort()
    turnAbort.signal.addEventListener('abort', abort, { once: true })
    messageSpeech.value = task
    const progress = reactive<ChatTurnProgress>({
      stage: 'generatingSpeech',
      text: content,
    })
    audioPreview.value = { turnId: step.id, progress }
    chat.requestPending = true
    try {
      const plan = await readTurnFeatures(task)
      signal.throwIfAborted()
      const { audio, warnings } = await getReplyFeatures(
        content,
        task,
        plan,
        step,
        progress,
      )
      signal.throwIfAborted()
      const target = messages.value.find((item) => item.id === id)
      if (!target || target.content !== content) return
      if (audio?.length) {
        stopMessageAudio(id)
        target.audio = audio
        void cacheMessageMedia(id, audio)
        playGeneratedAudio(id, audio)
      } else if (!warnings.length) {
        warnings.push(t('noSpeechText'))
      }
      if (warnings.length) showSnackbar(warnings.join('. '), 'warning', 5000)
    } catch (error: unknown) {
      if (signal.aborted) return
      showSnackbar(
        getRequestErrorMessage(error, t('createAudioFailed')),
        'warning',
        5000,
      )
      if (isChatTurnInterrupted(error)) await connectBackend()
    } finally {
      turnAbort.signal.removeEventListener('abort', abort)
      if (signal.aborted) {
        void cancelTurn(step.id, step.serverId).catch(() => undefined)
      } else {
        void deleteTurn(step.id).catch(() => undefined)
      }
      audioPreview.value = null
      messageSpeech.value = null
      chat.requestPending = false
    }
  }

  async function renderImageTurn(
    turn: ImageTurn,
    step: ChatTurnStep,
    assistantId: string,
  ) {
    const { signal } = step
    const progress = reactive(imageProgress(turn))
    replyProgress.value = progress
    scrollToBottom('chat-messages')

    const { imagePng, prompt } = await generateImageTurn(turn, step, progress)
    signal.throwIfAborted()
    const media = {
      imagePng,
      ...(turn.references?.length && { imageReferences: turn.references }),
    }
    await cacheMessageMedia(assistantId, media)
    signal.throwIfAborted()
    chat.addMessage({
      id: assistantId,
      role: 'assistant',
      content: t('generatedImage'),
      imageDetails: {
        ...turn.settings,
        prompt,
        ...(prompt !== turn.text && { originalPrompt: turn.text }),
      },
      ...media,
    })
  }

  async function doChatFlow(turn: PendingTurn) {
    if (turnAbort.signal.aborted || runningTurn) return
    const controller = new AbortController()
    runningTurn = controller
    const abort = () => controller.abort()
    turnAbort.signal.addEventListener('abort', abort, { once: true })
    const { signal } = controller
    const step = { id: turn.id, serverId: turn.serverId, signal }
    const userId = `${turn.id}:user`
    const assistantId = `${turn.id}:assistant`
    chat.requestPending = true
    preparingTurn.value =
      !turn.image && (!turn.request || !turn.features?.profiles)
    let shouldPlayBeep = false
    let waitingToReconnect = false
    let backendRestarted = false

    try {
      if (
        messages.value.some(
          (message: ChatMessage) => message.id === assistantId,
        )
      )
        return
      if (turn.image) {
        await renderImageTurn(turn, step, assistantId)
        shouldPlayBeep = true
        return
      }
      const progress = reactive<ChatTurnProgress>({ stage: 'preparingReply' })
      replyProgress.value = progress
      if (!turn.prompt && !turn.request) {
        if (!messages.value.some((message) => message.id === userId)) {
          chat.addMessage({ id: userId, role: 'user', content: turn.text })
        }
        turn.prompt = conversationMessages()
        saveChatTurn(turn)
      }
      scrollToBottom('chat-messages')
      const { modelId } = turn
      if (!turn.features?.profiles) {
        const previousRole = summaryParams.value.role
        turn.features = await readTurnFeatures()
        signal.throwIfAborted()
        if (turn.prompt && previousRole !== turn.features.summaryParams.role) {
          turn.prompt = conversationMessages(turn.features.summaryParams.role)
        }
        saveChatTurn(turn)
      }
      if (!turn.request) {
        const summary = turn.features.summaryParams ?? DEFAULT_SUMMARY_PARAMS
        let prompt = turn.prompt ?? conversationMessages(summary.role)
        if (selectedModelId.value !== modelId) {
          await applyModelSettings(modelId, { load: true })
          prompt = conversationMessages(summary.role)
        }
        signal.throwIfAborted()
        const request = constructRequest(modelId, prompt)
        const summarizer = turn.features.slots?.summaryModelId
        turn.request =
          summarizer != null
            ? await compactChat(
                turn,
                request,
                summarizer,
                summary,
                step,
                turn.features,
                progress,
              )
            : request
        signal.throwIfAborted()
        delete turn.prompt
        delete turn.compaction
        saveChatTurn(turn)
      }
      preparingTurn.value = false
      progress.stage = 'generatingReply'
      const assistantText = (await completeChat(turn.request, step)).trim()
      signal.throwIfAborted()
      if (!assistantText) {
        throw new Error('The chat model returned an empty response.')
      }
      shouldPlayBeep = true
      progress.text = assistantText
      const features = await getReplyFeatures(
        assistantText,
        turn,
        turn.features,
        step,
        progress,
      )
      const { nextModelId, warnings } = features
      signal.throwIfAborted()
      if (nextModelId !== null) {
        progress.stage = 'switchingChatModel'
        await switchAfterReply(modelId, nextModelId, warnings)
      }
      signal.throwIfAborted()
      progress.stage = 'finishingReply'
      await addAssistantMessage(assistantId, assistantText, signal, features)
      if (warnings.length > 0) {
        showSnackbar(warnings.join('. '), 'warning', 7000)
      }
    } catch (error: unknown) {
      if (signal.aborted) return
      waitingToReconnect = canReconnectTurn(error)
      backendRestarted = isChatTurnInterrupted(error)
      if (backendRestarted) {
        cancelInterruptedTurn()
        catalogReady.value = false
      } else if (waitingToReconnect) showConnectionError(error)
      else
        showSnackbar(
          getRequestErrorMessage(error, 'The chat request failed.'),
          'warning',
          3500,
        )
    } finally {
      turnAbort.signal.removeEventListener('abort', abort)
      if (runningTurn === controller) runningTurn = undefined
      if (!signal.aborted) {
        if (!waitingToReconnect && !backendRestarted) {
          setActiveTurn(null)
          void deleteTurn(turn.id).catch(() => undefined)
          if (shouldPlayBeep) {
            try {
              playBeep()
            } catch {
              // Keep model restoration independent from audio playback support.
            }
          }
        }
        preparingTurn.value = false
        chat.requestPending = false
        scrollToBottom('chat-messages')
      }
    }
    if (backendRestarted) await connectBackend()
  }

  async function switchAfterReply(
    previousModelId: number,
    nextModelId: number,
    warnings: string[],
  ) {
    try {
      if (previousModelId === nextModelId) {
        await postLoad(nextModelId)
        return
      }
      await applyModelSettings(nextModelId, { load: true })
    } catch (error: unknown) {
      if (interruptsTurn(error)) throw error
      warnings.push(getRequestErrorMessage(error, t('chatFlowSwitchFailed')))
    }
  }

  async function compactChat(
    turn: ChatTurn,
    request: ChatRequest,
    summarizer: number,
    summary: SummaryParams,
    step: ChatTurnStep,
    features: ChatTurnFeatures,
    progress: ChatTurnProgress,
  ): Promise<ChatRequest> {
    const { signal } = step
    const { contextSize } = request.chatParams
    const threshold = (contextSize * summary.triggerPercent) / 100
    const system = modelSettings.value.systemMessage
    const countTokens = (messages: ChatRequest['messages']) =>
      postTokenCount({ ...request, messages }, { signal })
    try {
      if (!turn.compaction) {
        const pause = chat.summaryPause
        if (
          pause?.modelId === summarizer &&
          pause.triggerPercent === summary.triggerPercent
        ) {
          return request
        }
        const covered = summariesByMessage(summaries.value)
        const candidates = messages.value.flatMap((message, index) => {
          if (
            !canSummarize(message) ||
            message.id === `${turn.id}:user` ||
            (message.id != null && covered.has(message.id))
          )
            return []
          return [{ message, index }]
        })
        if (!candidates.length) return request
        const settings = turnModelSettings(features.profiles, summarizer)
        if ((await countTokens(request.messages)) < threshold) {
          return request
        }
        progress.stage = 'summarizingChat'
        const { selected, tokens } = await summaryPrefix(
          candidates,
          (contextSize * summary.batchPercent) / 100,
          (prefix) =>
            countTokens(
              prefix.map(({ message: { role, content } }) => ({
                role,
                content,
              })),
            ),
        )
        signal.throwIfAborted()
        const selectedIds = selected.map(({ message, index }) => {
          message.id ??= `${turn.id}:original:${index}`
          return message.id
        })
        const previous = summary.includePrevious
          ? summaries.value.filter(({ messageIds }) => messageIds.length > 0)
          : []
        const source = selected.map(({ message: { role, content } }) => ({
          role,
          content,
        }))
        // Count prior summaries once and exclude the summarizer's instructions.
        const included =
          !previous.length && tokens != null
            ? tokens
            : await countTokens([
                ...previous.map(({ content }) => ({
                  role: 'user' as const,
                  content,
                })),
                ...source,
              ]).catch((error: unknown) => {
                signal.throwIfAborted()
                if (interruptsTurn(error)) throw error
                return null
              })
        signal.throwIfAborted()
        const model = models.value.find(({ id }) => id === summarizer)
        turn.compaction = {
          ...(model && {
            details: {
              modelId: summarizer,
              model: model.label,
              batchPercent: summary.batchPercent,
              contextPercent:
                included != null && contextSize > 0
                  ? (included * 100) / contextSize
                  : null,
            },
          }),
          messageIds: [
            ...previous.flatMap(({ messageIds }) => messageIds),
            ...selectedIds,
          ],
          replacedSummaryIds: previous.map(({ id }) => id),
          request: {
            chatParams: settings,
            modelEntryId: summarizer,
            chatModelId: turn.modelId,
            messages: summaryPrompt(
              settings.systemMessage?.trim() || t('defaultSummaryPrompt'),
              previous,
              source,
              summary.lastUserMessage,
            ),
          },
        }
        saveChatTurn(turn)
      }
      progress.stage = 'summarizingChat'
      const {
        request: summaryRequest,
        messageIds,
        replacedSummaryIds,
        details,
      } = turn.compaction
      const content = (await summarizeChat(summaryRequest, step)).trim()
      signal.throwIfAborted()
      if (!content) throw new Error(t('emptySummary'))
      chat.addSummary(
        { id: turn.id, content, messageIds, ...(details && { details }) },
        replacedSummaryIds,
      )
      const compacted = {
        ...request,
        messages: chatPrompt(
          system,
          messages.value,
          summaries.value,
          summary.role,
        ),
      }
      const promptTokens = await countTokens(compacted.messages).catch(
        (error: unknown) => {
          signal.throwIfAborted()
          if (interruptsTurn(error)) throw error
          return null
        },
      )
      signal.throwIfAborted()
      if (promptTokens !== null && promptTokens >= threshold) {
        chat.summaryPause = {
          modelId: summarizer,
          triggerPercent: summary.triggerPercent,
        }
        features.warnings.push(t('summaryCompactionPaused'))
      }
      return compacted
    } catch (error: unknown) {
      signal.throwIfAborted()
      if (interruptsTurn(error)) throw error
      features.warnings.push(
        getRequestErrorMessage(error, t('chatSummaryFailed')),
      )
      return request
    }
  }

  async function readTurnFeatures(
    speechTask?: MessageSpeech,
  ): Promise<ChatTurnFeatures> {
    const audioOnly = !!speechTask
    const readRules =
      !audioOnly && chatFlowAvailable.value
        ? getChatFlow().then(({ rules }) => rules)
        : Promise.resolve<ChatFlowRules>([])
    const [slotResult, savedRules] = await Promise.allSettled([
      speechTask
        ? getFeatureSlots({ signal: speechTask.controller.signal })
        : getFeatureSlots(),
      readRules,
    ])
    const warnings: string[] = []
    if (slotResult.status === 'rejected') {
      if (interruptsTurn(slotResult.reason)) throw slotResult.reason
      warnings.push(
        getRequestErrorMessage(slotResult.reason, t('loadFeatureSlotsFailed')),
      )
    }
    if (savedRules.status === 'rejected') {
      if (interruptsTurn(savedRules.reason)) throw savedRules.reason
      warnings.push(
        getRequestErrorMessage(savedRules.reason, t('chatFlowLoadFailed')),
      )
    }

    let slots = slotResult.status === 'fulfilled' ? slotResult.value : null
    if (slots) {
      imageSlots.value = slots
      summaryModelId.value = slots.summaryModelId
    }
    const summary = summaryParams.value
    const speechModel = models.value.find(({ id }) => id === slots?.ttsModelId)
    const engine = speechEngine(speechModel?.purpose)
    if (audioOnly && (!engine || slots?.ttsModelId == null)) {
      throw new Error(warnings[0] ?? t('selectSpeechModel'))
    }
    if (slots && engine?.projector && slots[engine.projector.field] == null) {
      // Keep classification and chat available while the required speech stage is incomplete.
      if (audioOnly) throw new Error(t('ttsProjectorMissing'))
      warnings.push(t('ttsProjectorMissing'))
      slots = { ...slots, ttsModelId: null }
    }
    const speech = speechModel?.ttsParams ?? DEFAULT_TTS_PARAMS
    const rules = savedRules.status === 'fulfilled' ? savedRules.value : []
    const ttsDescriptionRules =
      engine?.descriptions &&
      slots?.ttsModelId != null &&
      slots.t5ModelId != null
        ? await getTtsDescriptionRules(slots.ttsModelId)
            .then(({ rules }) => rules)
            .catch((error: unknown) => {
              if (interruptsTurn(error)) throw error
              warnings.push(
                getRequestErrorMessage(
                  error,
                  t('ttsDescriptionRulesLoadFailed'),
                ),
              )
              return []
            })
        : []
    const fallbackBertId = registeredBertId.value
    // Keep concurrent loading intact. Sequential playback only needs BERT for voice rules.
    if (
      audioOnly &&
      slots &&
      !ttsDescriptionRules.length &&
      slots.loadOrder !== 'CONCURRENT'
    ) {
      slots = { ...slots, bertModelId: null }
    }
    const profileIds = new Set([
      audioOnly ? null : slots?.summaryModelId,
      slots?.ttsModelId,
      ttsDescriptionRules.length ? slots?.t5ModelId : null,
      slots?.bertModelId,
      rules.length > 0 && slots?.bertModelId == null ? fallbackBertId : null,
    ])
    const profiles: ChatTurnFeatures['profiles'] = {}
    await Promise.all(
      [...profileIds].map(async (id) => {
        if (id == null) return
        try {
          profiles[id] = await readModelSettings(id)
        } catch (error: unknown) {
          if (interruptsTurn(error)) throw error
          profiles[id] = getRequestErrorMessage(
            error,
            t('loadModelSettingsFailed'),
          )
        }
      }),
    )
    return {
      slots,
      rules,
      ttsDescriptionRules,
      registeredBertId: fallbackBertId,
      warnings,
      profiles,
      summaryParams: { ...summary },
      ...(engine && { speechPurpose: engine.purpose }),
      ttsParams: { ...speech },
    }
  }

  function turnModelSettings(
    profiles: ChatTurnFeatures['profiles'],
    id: number,
  ): ChatParams {
    const settings = profiles[id]
    if (!settings || typeof settings === 'string') {
      throw new Error(settings ?? t('loadModelSettingsFailed'))
    }
    return settings
  }

  async function encodeReplyInput(
    turn: SpeechTask,
    profiles: ChatTurnFeatures['profiles'],
    modelId: number,
    messages: ChatRequest['messages'],
    speechModels: SpeechModels | undefined,
    step: ChatTurnStep,
  ): Promise<number[][] | undefined> {
    const settings = turnModelSettings(profiles, modelId)
    const index = step.index ?? 0
    while (turn.encoderChoices?.[index] !== 'skip') {
      step.signal.throwIfAborted()
      try {
        const result = await encodeChatInput(
          {
            chatParams: settings,
            modelEntryId: modelId,
            messages,
            truncateEncoderInput: turn.encoderChoices?.[index] === 'truncate',
            ...(speechModels && { speechModels }),
          },
          step,
        )
        step.signal.throwIfAborted()
        return result.embeddings
      } catch (error) {
        const limit = getEncoderContextLimit(error)
        if (!limit) throw error
        if (
          (await chooseEncoderInput(limit, modelId, settings, turn, step)) ===
          'skip'
        )
          return undefined
      }
    }
    return undefined
  }

  async function analyzeReplyEmotion(
    turn: SpeechTask,
    text: string,
    bertId: number,
    profiles: ChatTurnFeatures['profiles'],
    speechModels: SpeechModels | undefined,
    step: ChatTurnStep,
  ): Promise<GoEmotionClassifier | undefined> {
    const embeddings = await encodeReplyInput(
      turn,
      profiles,
      bertId,
      [{ role: 'user', content: text }],
      speechModels,
      step,
    )
    return embeddings ? classifyEmotion({ embeddings }, step) : undefined
  }

  async function getReplyFeatures(
    assistantText: string,
    turn: SpeechTask,
    plan: ChatTurnFeatures,
    step: ChatTurnStep,
    progress: ChatTurnProgress,
  ): Promise<AssistantReplyFeatures> {
    const {
      slots,
      rules,
      ttsDescriptionRules,
      registeredBertId,
      warnings: planWarnings,
      profiles,
    } = plan
    const warnings = [...planWarnings]
    const { encoderScope, ttsScope, loadOrder } = {
      ...DEFAULT_FEATURE_SLOT_OPTIONS,
      ...slots,
    }
    const ttsModelId = slots?.ttsModelId ?? null
    const t5ModelId = slots?.t5ModelId ?? null
    // Turns saved before engine selection always used Parler.
    const engine = speechEngine(plan.speechPurpose) ?? speechEngines[0]
    const speechSentences =
      ttsModelId === null ? [] : prepareSpeechSentences(assistantText, engine)
    const configuredBertId = slots?.bertModelId ?? null
    const bertId = configuredBertId ?? (rules.length ? registeredBertId : null)
    const useSpeechRules =
      engine.descriptions &&
      configuredBertId !== null &&
      t5ModelId !== null &&
      ttsDescriptionRules.length > 0
    const classifyBySentence =
      bertId !== null && encoderScope === 'PER_SENTENCE'
    const emotionSentences = classifyBySentence
      ? splitSentences(assistantText)
      : []
    const speechModels: SpeechModels | undefined =
      (loadOrder === 'CONCURRENT' ||
        (engine.descriptions && loadOrder === 'ENCODERS_FIRST')) &&
      speechSentences.length > 0
        ? {
            bertModelId: bertId,
            t5ModelId: useSpeechRules && bertId !== null ? t5ModelId : null,
            ttsModelId: loadOrder === 'CONCURRENT' ? ttsModelId : null,
          }
        : undefined

    const scores = new Map<string, GoEmotionClassifier>()
    if (bertId !== null) {
      // Classify repeated sentences once. Chat Flow never needs a second pass over the full reply.
      const texts = classifyBySentence
        ? new Set(
            emotionSentences
              .map(({ segment }) => segment.trim())
              .filter(Boolean),
          )
        : [assistantText]
      progress.stage = 'analyzingEmotion'
      for (const [index, text] of [...texts].entries()) {
        try {
          // BERT takes the even encoder step IDs and T5 takes the odd IDs on reconnect.
          const result = await analyzeReplyEmotion(
            turn,
            text,
            bertId,
            profiles,
            speechModels,
            {
              ...step,
              index: index * 2,
            },
          )
          if (result && Object.keys(result).length) scores.set(text, result)
        } catch (error: unknown) {
          step.signal.throwIfAborted()
          if (interruptsTurn(error)) throw error
          const warning = getRequestErrorMessage(
            error,
            t('chatFlowClassifierFailed'),
          )
          if (!warnings.includes(warning)) warnings.push(warning)
        }
      }
    }

    const sentenceEmotions = classifyBySentence
      ? emotionSentences.flatMap(({ segment, start }) => {
          const text = segment.trim()
          const result = scores.get(text)
          if (!result) return []
          const from = start + segment.length - segment.trimStart().length
          return [{ start: from, end: from + text.length, scores: result }]
        })
      : undefined
    // Count every occurrence in the transcript, including sentences that shared a BERT request.
    const emotion = replyEmotionScores(
      sentenceEmotions,
      scores.get(assistantText),
    )
    const nextModelId =
      emotion && rules.length && 'modelId' in turn
        ? findChatFlowTarget(
            rules,
            turn.modelId,
            emotion,
            new Set(chatModels.value.map((model) => model.id)),
          )
        : null
    let audio: string[] | undefined
    if (slots && ttsModelId !== null && speechSentences.length) {
      const useSentenceVoice = classifyBySentence && ttsScope === 'PER_SENTENCE'
      const responseDescription =
        useSpeechRules && !useSentenceVoice && emotion
          ? findTtsDescription(ttsDescriptionRules, emotion)
          : undefined
      const descriptions = speechSentences.map(({ source }) => {
        if (!useSpeechRules || !useSentenceVoice) return responseDescription
        const sentenceScores = scores.get(source)
        return sentenceScores
          ? findTtsDescription(ttsDescriptionRules, sentenceScores)
          : undefined
      })
      const clips = planSpeechClips(
        speechSentences,
        descriptions,
        ttsScope,
        engine,
      )
      audio = await generateSpeechAudio(
        turn,
        engine,
        clips,
        slots,
        speechModels,
        profiles,
        plan.ttsParams ?? { ...DEFAULT_TTS_PARAMS },
        warnings,
        step,
        progress,
      )
    }
    return { audio, emotion, sentenceEmotions, nextModelId, warnings }
  }

  async function generateSpeechAudio(
    turn: SpeechTask,
    engine: SpeechEngine,
    clips: SpeechClip[],
    slots: FeatureSlots,
    speechModels: SpeechModels | undefined,
    profiles: ChatTurnFeatures['profiles'],
    ttsSettings: TtsParams,
    warnings: string[],
    step: ChatTurnStep,
    progress: ChatTurnProgress,
  ): Promise<string[] | undefined> {
    const { ttsModelId, t5ModelId, loadOrder } = slots
    if (ttsModelId === null) return undefined
    const wholeResponse = slots.ttsScope === 'PER_RESPONSE'
    const speechClips = reactive(
      clips.map(({ sourceEnd, continuesSentence }) => ({
        sourceEnd,
        ...(continuesSentence && { continuesSentence }),
        complete: false,
      })),
    )
    if (!wholeResponse) progress.speechClips = speechClips
    const embeddings = new Map<string, number[][]>()
    const addSpeechWarning = (
      summary: string,
      error: unknown,
      fallback: string,
    ) => {
      const warning = `${summary}. ${getRequestErrorMessage(error, fallback)}`
      if (!warnings.includes(warning)) warnings.push(warning)
    }

    const audio: string[] = []
    try {
      const chatParams = turnModelSettings(profiles, ttsModelId)
      const descriptions = [
        ...new Set(
          clips.flatMap(({ description }) =>
            description ? [description] : [],
          ),
        ),
      ]
      if (t5ModelId !== null && descriptions.length) {
        progress.stage = 'encodingSpeech'
        for (const [index, description] of descriptions.entries()) {
          try {
            const result = await encodeReplyInput(
              turn,
              profiles,
              t5ModelId,
              [{ role: 'system', content: description }],
              speechModels,
              { ...step, index: index * 2 + 1 },
            )
            if (result) embeddings.set(description, result)
          } catch (error: unknown) {
            step.signal.throwIfAborted()
            if (interruptsTurn(error)) throw error
            addSpeechWarning(
              'T5 encoder unavailable; continuing without embeddings',
              error,
              'No error details were returned.',
            )
          }
        }
      }
      progress.stage = 'generatingSpeech'
      const companions = loadOrder === 'CONCURRENT' ? speechModels : undefined
      if (ttsSettings.streamGeneration) {
        const voiceIndices = new Map(
          Array.from(embeddings.keys(), (description, index) => [
            description,
            index,
          ]),
        )
        progress.trackStreamClips = !wholeResponse
        const wav = await synthesizeSpeechStream(
          {
            modelEntryId: ttsModelId,
            chatParams,
            ttsParams: {
              ...ttsSettings,
              concurrentContexts: 1,
              gpuMemoryBudgetMiB: null,
            },
            ...(companions && { speechModels: companions }),
            clips: clips.map(({ text, description }) => {
              const embeddingIndex = description
                ? voiceIndices.get(description)
                : undefined
              return embeddingIndex === undefined
                ? { text }
                : { text, embeddingIndex }
            }),
            embeddings: Array.from(embeddings.values()),
          },
          step,
        )
        step.signal.throwIfAborted()
        for (const clip of speechClips) clip.complete = true
        return [`data:audio/wav;base64,${wav}`]
      }
      const gpuLayers = models.value.find(
        ({ id }) => id === ttsModelId,
      )?.gpuLayers
      while (speechClips.some((clip) => !clip.complete)) {
        const serialAdmission = ttsSettings.gpuMemoryBudgetMiB != null
        const concurrentContexts = serialAdmission
          ? gpuLayers === 0
            ? 1
            : clips.length
          : ttsSettings.concurrentContexts
        const unfinished = speechClips.flatMap(({ complete }, index) =>
          complete ? [] : [index],
        )
        const errors = await renderSpeechClips(
          unfinished,
          concurrentContexts,
          async (index, admitted) => {
            step.signal.throwIfAborted()
            const clip = clips[index]!
            const progressClip = speechClips[index]!
            const { text, description } = clip
            const voiceEmbedding = description
              ? embeddings.get(description)
              : undefined
            const ttsRequest: TtsClipRequest = {
              chatParams,
              ttsParams: { ...ttsSettings, concurrentContexts },
              modelEntryId: ttsModelId,
              messages: [{ role: 'user', content: text }],
              ...(voiceEmbedding && { embeddings: voiceEmbedding }),
              ...(companions && { speechModels: companions }),
            }
            audio[index] = await synthesizeSpeechClip(
              ttsRequest,
              { ...step, index },
              admitted,
            )
            step.signal.throwIfAborted()
            progressClip.complete = true
          },
          serialAdmission,
        )

        if (!errors.length) break
        const interrupted = errors.find(interruptsTurn)
        if (interrupted) throw interrupted
        const recoverable = errors.flatMap((error) => {
          const memory = getModelMemoryFailure(error)
          const contexts = memory?.concurrentSpeechContexts
          return memory?.stage === 'CONTEXT' &&
            contexts != null &&
            Number.isSafeInteger(contexts) &&
            contexts > 1 &&
            contexts <= concurrentContexts
            ? [{ model: memory.modelLabel, contexts }]
            : []
        })
        const retry = recoverable[0]
        if (!retry || recoverable.length !== errors.length) {
          throw errors.find(isModelMemoryFailure) ?? errors[0]
        }
        const contexts = recoverable.reduce(
          (lowest, failure) => Math.min(lowest, failure.contexts),
          concurrentContexts,
        )
        await lowerSpeechConcurrency(
          retry.model,
          contexts,
          ttsModelId,
          ttsSettings,
          turn,
          step.signal,
        )
      }
      if (audio.length) {
        return wholeResponse
          ? [await blobToDataUrl(decodeSpeechAudio(audio, engine.sampleRate))]
          : await Promise.all(
              audio.map((pcm) =>
                blobToDataUrl(decodeSpeechAudio(pcm, engine.sampleRate)),
              ),
            )
      }
    } catch (error: unknown) {
      step.signal.throwIfAborted()
      if (interruptsTurn(error)) throw error
      addSpeechWarning(
        t('modelId' in turn ? 'speechUnavailable' : 'createAudioFailed'),
        error,
        'No error details were returned.',
      )
    }
    return undefined
  }
</script>

<style scoped>
  .memory-reading {
    font-size: clamp(0.625rem, 21cqi, 0.875rem);
  }

  .memory-label {
    font-size: min(1em, 0.75rem);
  }

  .home-view :deep(.animate-pulse) {
    animation: pulse-effect 2s cubic-bezier(0.4, 0, 0.6, 1) infinite;
  }

  @media (hover: hover) and (prefers-reduced-motion: no-preference) {
    .home-view :deep(.animate-pulse-on-hover:hover) {
      animation: pulse-effect 2s cubic-bezier(0.4, 0, 0.6, 1) infinite;
    }
  }

  @keyframes pulse-effect {
    0%,
    100% {
      opacity: 1;
    }

    50% {
      opacity: 0.4;
    }
  }
</style>

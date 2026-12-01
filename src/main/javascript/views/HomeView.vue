<template>
  <div class="container">
    <TopBar @toggle-drawer="toggleDrawer">
      <template #actions>
        <ApplicationSettings
          :t5-configured="t5Configured"
          :ignore-top-emotion="ignoreTopEmotion"
          @save-state="saveState"
          @clear-chat="clearChat"
          @update-ignore-top-emotion="updateIgnoreTopEmotion"
        >
          <template #saved-states>
            <v-card min-width="80vw" max-width="90vw" class="pa-4">
              <ChatStateSelect
                :chat-state-identifier-map="chatStateIdentifierMap"
                @load-state="loadState"
                @delete-state="deleteState"
                @select-year="loadStateIdentifiers"
              />
            </v-card>
          </template>
        </ApplicationSettings>
      </template>
    </TopBar>

    <SideDrawer v-model:drawer="drawer">
      <template #content>
        <ChatLoadModel
          :disabled="requestPending"
          :models="models"
          :active-model-id="selectedModelId"
          :read-model-params="readModelSettings"
          :save-model-params="saveRegisteredModelSettings"
          @model-selected="selectModel"
          @entry-saved="onEntrySaved"
          @entry-deleted="onEntryDeleted"
        >
          <template #actions>
            <FeatureSlotsDialog
              :models="models"
              :disabled="requestPending"
              :read-slots="refreshFeatureSlots"
              :save-slots="saveFeatureSlots"
            />
            <ChatFlowDialog
              v-if="chatFlowAvailable"
              :models="chatModels"
              :disabled="requestPending"
              :read-rules="readChatFlow"
              :save-rules="saveChatFlow"
            />
          </template>
        </ChatLoadModel>
        <ChatSettings
          :key="selectedModelId ?? undefined"
          v-model:settings="chatTextSettings"
          :disabled="loadingModelSettings || updatingState"
        />
      </template>
    </SideDrawer>

    <div v-if="catalogReady && chatModelId === null" class="pa-4">
      <v-alert variant="tonal" type="info">
        <div class="d-flex align-center flex-wrap ga-3">
          {{ t('noChatModel') }}
          <v-btn
            size="small"
            variant="text"
            data-drawer-toggle
            @click="drawer = true"
          >
            {{ t('configureModels') }}
          </v-btn>
        </div>
      </v-alert>
    </div>

    <ChatMessages
      ref="chatMessagesRef"
      :messages="messages"
      :editing="editing"
      :typing="isTyping"
      @edit-message="editMessage"
      @delete-message="deleteMessage"
      @update-message-content="updateMessageContent"
    />

    <BottomBar>
      <ChatBottom
        :messages-length="chatCount"
        :max-tokens="chatSettings.contextSize"
        :current-tokens="tokenCount"
      >
        <template #prepend>
          <ChatInput
            :disabled="requestPending || !catalogReady || chatModelId === null"
            @send-message="sendMessage"
          />
        </template>
        <template #append>
          <label
            class="text-body-small d-inline-flex align-center cursor-pointer"
          >
            <input v-model="forceNewContext" type="checkbox" class="mr-2" />
            {{ $t('forceNewContextCheckboxTitle') }}
          </label>
        </template>
      </ChatBottom>
    </BottomBar>
  </div>
</template>

<script setup lang="ts">
  import { ref, computed, onMounted, watch } from 'vue'
  import { useStore } from 'vuex'
  import { showSnackbar } from '@/composables/useSnackbar'
  import { key } from '@/store'
  import {
    ChatFlow,
    ChatMessage,
    ChatMessageId,
    ChatRequest,
    FeatureSlots,
    ChatStateIdentifierMap,
    GoEmotionClassifier,
  } from '@/types'
  import { useI18n } from 'vue-i18n'
  const { t } = useI18n()

  import TopBar from '@/components/layout/TopBar.vue'
  import ApplicationSettings from '@/components/layout/ApplicationSettings.vue'
  import BottomBar from '@/components/layout/BottomBar.vue'
  import SideDrawer from '@/components/layout/SideDrawer.vue'

  import ChatSettings from '@/components/chat/settings/ChatSettings.vue'
  import ChatLoadModel from '@/components/chat/settings/ChatLoadModel.vue'
  import FeatureSlotsDialog from '@/components/chat/settings/FeatureSlotsDialog.vue'
  import ChatFlowDialog from '@/components/chat/settings/ChatFlowDialog.vue'

  import ChatBottom from '@/components/chat/ChatBottom.vue'
  import ChatInput from '@/components/chat/ChatInput.vue'
  import ChatMessages from '@/components/chat/ChatMessages.vue'
  import ChatStateSelect from '@/components/chat/ChatStateSelect.vue'

  import * as T from '@/store/chat.types'
  import {
    postEncoder,
    postClassifier,
    postTts,
    postCompletions,
    postTokenCount,
  } from '@/api/chat'
  import {
    postChatState,
    postRestore,
    deleteChatState,
    getChatStateIdentifiers,
  } from '@/api/chat-state'
  import { scrollToBottom, useAudio } from '@/composables'
  import { useModelCatalog } from '@/composables/useModelCatalog'
  import { generateUniqueId } from '@/utils/id'
  import { getModelEntries, getSelection, postLoad } from '@/api/model-entry'
  import { blobToDataUrl } from '@/utils/blob'
  import { findChatFlowTarget } from '@/utils/chat-flow'
  import { getRequestErrorMessage } from '@/utils/request'
  import { getDominantEmotionTone } from '@/utils/emotion'
  import { extractEncoderEmbeddings } from '@/utils/encoder'
  import { decodeParlerAudio, sanitizeParlerSentences } from '@/utils/parler'

  interface AssistantReplyFeatures {
    audio?: string[]
    emotion?: GoEmotionClassifier
    nextModelId: number | null
    warnings: string[]
  }

  const chatStateIdentifierMap = ref<ChatStateIdentifierMap>(new Map())
  const chatMessagesRef = ref<{
    playMessageAudio: (
      messageId: ChatMessageId,
      audioData: string | string[],
    ) => Promise<boolean>
  } | null>(null)
  const { playBeep } = useAudio()

  // Store
  const store = useStore(key)

  // UI state
  const editing = ref<ChatMessageId[]>([])
  const drawer = ref(false)
  const isTyping = ref(false)
  const updatingState = ref(false)

  const forceNewContext = ref(
    localStorage.getItem('forceNewContext') === 'true',
  )
  const ignoreTopEmotion = ref(
    localStorage.getItem('ignoreTopEmotion') === 'true',
  )

  watch(forceNewContext, (newValue) => {
    localStorage.setItem('forceNewContext', String(newValue))
  })

  const tokenCount = ref(0)
  const {
    models,
    chatModels,
    registeredBertId,
    chatFlowAvailable,
    selectedModelId,
    chatModelId,
    chatSettings,
    modelSettings,
    chatTextSettings,
    readModelSettings,
    saveRegisteredModelSettings,
    loadingModelSettings,
    featureSlots,
    refreshFeatureSlots,
    saveFeatureSlots,
    readChatFlow,
    saveChatFlow,
    preferredChatModel,
    applyModelSettings,
    waitForSaves,
    selectModel,
    onEntrySaved,
    onEntryDeleted,
  } = useModelCatalog(() => void updateTokenCount())

  // Derived state
  const requestPending = computed(() => store.getters.requestPending)
  const catalogReady = ref(false)
  const t5Configured = computed(() => featureSlots.value?.t5ModelId != null)
  const messages = computed(() => store.getters.chatList)
  const chatCount = computed(() => store.getters.chatCount)

  onMounted(async () => {
    store.commit(T.SET_MODELS, [])
    const previousId = selectedModelId.value
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    try {
      const [entries, selection] = await Promise.all([
        getModelEntries(),
        getSelection(),
      ])
      store.commit(T.SET_MODELS, entries)
      void refreshFeatureSlots().catch(() => undefined)
      const locallySelected = entries.some(
        (entry) => entry.id === previousId && entry.purpose === 'CHAT',
      )
      if (!locallySelected || !store.state.chatStateSettings)
        await applyModelSettings(
          preferredChatModel(
            locallySelected ? previousId : selection.modelEntryId,
          ),
        )
      catalogReady.value = true
      void updateTokenCount()
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('loadModelSettingsFailed')),
        'warning',
        3500,
      )
    } finally {
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, false)
    }
  })

  function conversationMessages(): ChatMessage[] {
    return [
      { role: 'system', content: modelSettings.value.systemMessage },
      ...messages.value.map(({ role, content }: ChatMessage) => ({
        role,
        content,
      })),
    ]
  }

  function constructRequest(
    modelEntryId = selectedModelId.value,
    prompt = conversationMessages(),
  ): ChatRequest {
    return { ...chatSettings.value, modelEntryId, messages: prompt }
  }

  // Drawer
  function toggleDrawer() {
    drawer.value = !drawer.value
  }

  function updateIgnoreTopEmotion(value: boolean) {
    ignoreTopEmotion.value = value
    localStorage.setItem('ignoreTopEmotion', String(value))
  }

  // Chat message operations
  async function sendMessage(text: string) {
    const modelId = chatModelId.value
    if (requestPending.value || !catalogReady.value || modelId === null) return
    store.dispatch(T.ADD_MESSAGE_ACTION, {
      id: generateUniqueId(),
      role: 'user',
      content: text,
    })
    scrollToBottom('chat-messages')
    await doChatFlow(modelId)
    scrollToBottom('chat-messages')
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
    store.dispatch(T.UPDATE_MESSAGE_ACTION, { id, content })
    editing.value = editing.value.filter((editingId) => editingId !== id)
    updateTokenCount()
  }

  function deleteMessage(id: ChatMessageId) {
    store.dispatch(T.DELETE_MESSAGE_ACTION, { id })
    editing.value = editing.value.filter((editingId) => editingId !== id)
    updateTokenCount()
  }

  let tokenCountRequest = 0
  async function updateTokenCount() {
    const requestId = ++tokenCountRequest
    const request = constructRequest()
    if (
      request.modelEntryId === null ||
      !request.messages.some((message) => message.content.trim())
    ) {
      tokenCount.value = 0
      return
    }
    try {
      const count = await postTokenCount(request)
      if (requestId === tokenCountRequest) tokenCount.value = count
    } catch {
      if (requestId === tokenCountRequest) tokenCount.value = -1
    }
  }

  async function loadState(id: number) {
    if (requestPending.value) return
    updatingState.value = true
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    try {
      await waitForSaves()
      const data = await postRestore(id)
      const restoredCatalog = data.configuration ? data.modelEntries : undefined
      const savedChatModel = (restoredCatalog ?? models.value).find(
        (entry) =>
          entry.id === (data.modelEntryId ?? data.chatParams.modelEntryId) &&
          entry.purpose === 'CHAT',
      )
      store.dispatch(T.SET_STATE_FROM_REQUEST_ACTION, {
        saved: data,
        modelId:
          savedChatModel?.id ??
          (restoredCatalog
            ? (restoredCatalog.find((entry) => entry.purpose === 'CHAT')?.id ??
              null)
            : chatModelId.value),
      })
      void refreshFeatureSlots().catch(() => undefined)
      editing.value = []
      void updateTokenCount()
      showSnackbar(t('loadedStateMessage'), 'success', 2500)
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('loadStateFailed')),
        'warning',
        3500,
      )
    } finally {
      updatingState.value = false
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, false)
    }
  }

  async function deleteState(id: number) {
    await deleteChatState(id)
    for (const [, logArray] of chatStateIdentifierMap.value.entries()) {
      const index = logArray.findIndex((item) => item.id === id)
      if (index !== -1) {
        logArray.splice(index, 1)
        break
      }
    }
  }

  async function saveState() {
    if (requestPending.value) return
    updatingState.value = true
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    try {
      await waitForSaves()
      const working = store.state.chatStateSettings
      const { id, timestamp } = await postChatState({
        chatParams: modelSettings.value,
        modelEntryId: selectedModelId.value,
        messages: [
          { role: 'system', content: modelSettings.value.systemMessage },
          ...store.state.chatList.map((message) => ({
            ...message,
            audio:
              typeof message.audio === 'string'
                ? [message.audio]
                : message.audio,
          })),
        ],
        modelChatParams: working?.modelChatParams,
        configuration: working?.configuration,
      })
      chatStateIdentifierMap.value
        .get(new Date(timestamp).getFullYear())
        ?.push({ id, timestamp })
      showSnackbar(t('savedStateMessage'), 'success', 2500)
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('saveStateFailed')),
        'warning',
        3500,
      )
    } finally {
      updatingState.value = false
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, false)
    }
  }

  async function loadStateIdentifiers(year: number) {
    if (!chatStateIdentifierMap.value.has(year)) {
      const currentYear = await getChatStateIdentifiers(year)
      chatStateIdentifierMap.value.set(year, currentYear)
    }
  }

  async function clearChat() {
    if (requestPending.value) return
    store.dispatch(T.CLEAR_CHAT_ACTION)
    editing.value = []
    tokenCountRequest++
    tokenCount.value = 0
    showSnackbar(t('clearedStateMessage'), 'success', 2500)
    if (!store.state.chatStateSettings) return
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    try {
      await applyModelSettings(chatModelId.value, { fromCatalog: true })
      void refreshFeatureSlots().catch(() => undefined)
      void updateTokenCount()
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('loadModelSettingsFailed')),
        'warning',
        3500,
      )
    } finally {
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, false)
    }
  }

  function addAssistantMessage(
    content: string,
    emotion?: GoEmotionClassifier,
    audio?: string[],
  ) {
    const id = generateUniqueId()
    const message: ChatMessage = { id, role: 'assistant', content }
    if (emotion) message.emotion = emotion
    if (audio) message.audio = audio
    store.dispatch(T.ADD_MESSAGE_ACTION, message)
    isTyping.value = false

    if (audio) {
      void chatMessagesRef.value
        ?.playMessageAudio(id, audio)
        .then((started) => {
          if (!started) {
            showSnackbar('Could not play generated audio.', 'warning', 2500)
          }
        })
    }
  }

  async function doChatFlow(modelId: number) {
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    isTyping.value = true
    let shouldPlayBeep = false
    let shouldUpdateTokenCount = false

    try {
      const latestUserMessage = [...messages.value]
        .reverse()
        .find((message) => message.role === 'user')
      if (!latestUserMessage) {
        throw new Error('Add a user message before chatting.')
      }
      if (selectedModelId.value !== modelId) {
        await applyModelSettings(modelId, { load: true })
      }
      const assistantText = (
        await postCompletions(constructRequest(modelId), forceNewContext.value)
      ).trim()
      if (!assistantText) {
        throw new Error('The chat model returned an empty response.')
      }
      shouldPlayBeep = true
      const { audio, emotion, nextModelId, warnings } = await getReplyFeatures(
        assistantText,
        modelId,
      )
      shouldUpdateTokenCount = true
      addAssistantMessage(assistantText, emotion, audio)
      if (nextModelId !== null)
        await switchAfterReply(modelId, nextModelId, warnings)
      if (warnings.length > 0) {
        showSnackbar(warnings.join('. '), 'warning', 7000)
      }
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, 'The chat request failed.'),
        'warning',
        3500,
      )
    } finally {
      if (shouldPlayBeep) {
        try {
          playBeep()
        } catch {
          // Keep model restoration independent from audio playback support.
        }
      }
      isTyping.value = false
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, false)
      if (shouldUpdateTokenCount) void updateTokenCount()
    }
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
      const label = chatModels.value.find(
        (entry) => entry.id === nextModelId,
      )?.label
      if (warnings.length === 0) {
        showSnackbar(t('chatFlowSwitchedModel', { label }), 'success', 2500)
      }
    } catch (error: unknown) {
      warnings.push(getRequestErrorMessage(error, t('chatFlowSwitchFailed')))
    }
  }

  async function getReplyFeatures(
    assistantText: string,
    previousModelId: number,
  ): Promise<AssistantReplyFeatures> {
    const readRules = chatFlowAvailable.value
      ? readChatFlow()
      : Promise.resolve<ChatFlow>([])
    const [slotResult, savedRules] = await Promise.allSettled([
      refreshFeatureSlots(),
      readRules,
    ])
    const warnings: string[] = []
    if (slotResult.status === 'rejected') {
      warnings.push(
        getRequestErrorMessage(slotResult.reason, t('loadFeatureSlotsFailed')),
      )
    }
    if (savedRules.status === 'rejected') {
      warnings.push(
        getRequestErrorMessage(savedRules.reason, t('chatFlowLoadFailed')),
      )
    }

    const slots = slotResult.status === 'fulfilled' ? slotResult.value : null
    const rules = savedRules.status === 'fulfilled' ? savedRules.value : []
    const sentences =
      slots?.ttsModelId != null ? sanitizeParlerSentences(assistantText) : []
    const voiceBertId = sentences.length ? slots?.bertModelId : null
    const routingBertId = rules.length
      ? (slots?.bertModelId ?? registeredBertId.value)
      : null
    const bertId = voiceBertId ?? routingBertId

    let emotion: GoEmotionClassifier | undefined
    let dominantEmotion = 'happy'
    if (bertId !== null) {
      try {
        const bertRequest = {
          ...(await readModelSettings(bertId)),
          modelEntryId: bertId,
          messages: [{ role: 'user' as const, content: assistantText }],
        }
        const bertOutput = await postEncoder(bertRequest, {
          applyTemplate: false,
          withEmbeddings: true,
        })
        const { embeddings } = extractEncoderEmbeddings(bertOutput)
        emotion = await postClassifier({ embeddings }, 'bert-go-emotion')
        if (voiceBertId != null) {
          dominantEmotion = getDominantEmotionTone(
            emotion,
            ignoreTopEmotion.value,
          )
        }
      } catch (error: unknown) {
        emotion = undefined
        warnings.push(
          getRequestErrorMessage(error, t('chatFlowClassifierFailed')),
        )
      }
    }

    const nextModelId =
      emotion && rules.length
        ? findChatFlowTarget(
            rules,
            previousModelId,
            emotion,
            new Set(chatModels.value.map((model) => model.id)),
          )
        : null
    const audio = slots
      ? await generateAssistantAudio(
          sentences,
          slots,
          dominantEmotion,
          warnings,
        )
      : undefined
    return { audio, emotion, nextModelId, warnings }
  }

  async function generateAssistantAudio(
    sentences: string[],
    slots: FeatureSlots,
    dominantEmotion: string,
    warnings: string[],
  ): Promise<string[] | undefined> {
    if (slots.ttsModelId === null || sentences.length === 0) return
    let embeddings: number[][] | undefined
    const addSpeechWarning = (
      summary: string,
      error: unknown,
      fallback: string,
    ) => {
      warnings.push(`${summary}: ${getRequestErrorMessage(error, fallback)}`)
    }

    const audio: string[] = []
    try {
      const ttsSettings = await readModelSettings(slots.ttsModelId)
      const description = (
        ttsSettings.ttsDescription ??
        'A speaker talks at a moderate pace in a ${emotion} tone with clear, natural audio.'
      )
        .replaceAll('\\${emotion}', dominantEmotion)
        .replaceAll('${emotion}', dominantEmotion)
      if (slots.t5ModelId !== null && description.trim()) {
        try {
          const t5Request = {
            ...(await readModelSettings(slots.t5ModelId)),
            modelEntryId: slots.t5ModelId,
            messages: [{ role: 'system' as const, content: description }],
          }
          const encoderOutput = await postEncoder(t5Request, {
            applyTemplate: false,
            withEmbeddings: true,
          })
          embeddings = extractEncoderEmbeddings(encoderOutput).embeddings
        } catch (error: unknown) {
          addSpeechWarning(
            'T5 encoder unavailable; continuing without embeddings',
            error,
            'No error details were returned.',
          )
        }
      }
      for (const sentence of sentences) {
        const ttsRequest: ChatRequest = {
          ...ttsSettings,
          modelEntryId: slots.ttsModelId,
          messages: [{ role: 'user', content: sentence }],
          embeddings,
        }
        const audioPcm = await postTts(ttsRequest)
        audio.push(await blobToDataUrl(decodeParlerAudio(audioPcm)))
      }
    } catch (error: unknown) {
      audio.length = 0
      addSpeechWarning(
        'Parler TTS unavailable; showing the response as text',
        error,
        'No error details were returned.',
      )
    }

    return audio.length > 0 ? audio : undefined
  }
</script>

<style scoped lang="scss">
  .container {
  }

  .v-theme--dark.v-list {
    background-color: transparent;
  }
</style>

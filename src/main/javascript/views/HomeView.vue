<template>
  <div class="container">
    <TopBar
      :chat-params-log-identifier-map="chatParamsLogIdentifierMap"
      :t5-configured="t5Configured"
      :ignore-top-emotion="ignoreTopEmotion"
      @toggle-drawer="toggleDrawer"
      @get-chat-params-log="doGetChatParamsLog"
      @post-chat-params-log="doPostChatParamsLog"
      @clear-chat="clearChat"
      @get-chat-params-logs="doGetChatParamsLogs"
      @delete-chat-params-log="doDeleteChatParamsLog"
      @update-ignore-top-emotion="updateIgnoreTopEmotion"
    />

    <SideDrawer v-model:drawer="drawer">
      <template #content>
        <ChatSettings
          :system-message="systemMessage"
          :scratch-pad="scratchPad"
          :chat-count="chatCount"
          :context-size="contextSize"
          :batch-size="batchSize"
          :u-batch-size="uBatchSize"
          :max-tokens="maxTokens"
          :soft-limit="softLimit"
          :soft-limit-penalty="softLimitPenalty"
          :dry-allowed-length="dryAllowedLength"
          :dry-base="dryBase"
          :dry-multiplier="dryMultiplier"
          :dry-penalty-last-n="dryPenaltyLastN"
          :dynamic-temperature="dynamicTemperature"
          :freq-penalty="freqPenalty"
          :min-p="minP"
          :top-k="topK"
          :banned-phrases="bannedPhrases"
          :penalty-last-n="penaltyLastN"
          :presence-penalty="presencePenalty"
          :repeat-penalty="repeatPenalty"
          :rng-seed="rngSeed"
          :temperature="temperature"
          @update-context-size="updateContextSize"
          @update-batch-size="updateBatchSize"
          @update-ubatch-size="updateUBatchSize"
          @update-max-tokens="updateMaxTokens"
          @update-soft-limit="updateSoftLimit"
          @update-soft-limit-penalty="updateSoftLimitPenalty"
          @update-scratchpad="updateScratchPad"
          @update-dry-allowed-length="updateDryAllowedLength"
          @update-dry-base="updateDryBase"
          @update-dry-multiplier="updateDryMultiplier"
          @update-dry-penalty-last-n="updateDryPenaltyLastN"
          @update-dynamic-temperature="updateDynamicTemperature"
          @update-freq-penalty="updateFreqPenalty"
          @update-min-p="updateMinP"
          @update-top-k="updateTopK"
          @update-banned-phrases="updateBannedPhrases"
          @update-penalty-last-n="updatePenaltyLastN"
          @update-presence-penalty="updatePresencePenalty"
          @update-repeat-penalty="updateRepeatPenalty"
          @update-rng-seed="updateRngSeed"
          @update-temperature="updateTemperature"
          @update-system-message="updateSystemMessage"
        />
        {{ $t('loadedModelSlotLabel') }}: {{ modelSlot }}
        <ChatLoadModel
          :disabled="requestPending > 0 || !applicationConfig"
          :models-list="modelsList"
          @model-selected="reloadModel"
        ></ChatLoadModel>
      </template>
    </SideDrawer>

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
        :max-tokens="contextSize"
        :current-tokens="tokenCount"
        :editing="editing"
      >
        <template #prepend>
          <ChatInput
            :disabled="requestPending > 0 || !applicationConfig"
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
    ChatMessage,
    ChatParams,
    ChatParamsLog,
    ChatParamsLogIdentifierMap,
    ApplicationConfig,
    GoEmotionClassifier,
  } from '@/types'
  import { useI18n } from 'vue-i18n'
  const { t } = useI18n()

  import TopBar from '@/components/layout/TopBar.vue'
  import BottomBar from '@/components/layout/BottomBar.vue'
  import SideDrawer from '@/components/layout/SideDrawer.vue'

  import ChatSettings from '@/components/chat/settings/ChatSettings.vue'
  import ChatLoadModel from '@/components/chat/settings/ChatLoadModel.vue'

  import ChatBottom from '@/components/chat/ChatBottom.vue'
  import ChatInput from '@/components/chat/ChatInput.vue'
  import ChatMessages from '@/components/chat/ChatMessages.vue'

  import * as T from '@/store/chat.types'
  import {
    postEncoder,
    postClassifier,
    postTts,
    postCompletions,
    postTokenCount,
    postChatParamsLog,
    getChatParamsLog,
    deleteChatParamsLog,
    postReloadModel,
    getChatParamsLogIdentifiers,
    getModelsList,
    getModelSlot,
    getApplicationConfig,
  } from '@/api/chat'
  import { scrollToBottom, useAudio } from '@/composables'
  import { generateUniqueId } from '@/utils/id'
  import { getConfiguredSlot } from '@/utils/application-config'
  import { blobToDataUrl } from '@/utils/blob'
  import { getRequestErrorMessage } from '@/utils/request'
  import { getDominantEmotionTone } from '@/utils/emotion'
  import { extractEncoderEmbeddings } from '@/utils/encoder'
  import { decodeParlerAudio, sanitizeParlerSentences } from '@/utils/parler'

  interface TtsGenerationResult {
    audio: string[]
    emotion?: GoEmotionClassifier
  }

  const chatParamsLogIdentifierMap = ref<ChatParamsLogIdentifierMap>(new Map())
  const chatMessagesRef = ref<{
    playMessageAudio: (
      messageId: string | number,
      audioData: string | string[],
    ) => Promise<boolean>
  } | null>(null)
  const { playBeep } = useAudio()

  // Store
  const store = useStore(key)

  // UI state
  const editing = ref<number[]>([false])
  const drawer = ref(false)
  const isTyping = ref(false)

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
  const modelsList = ref<string[]>([])
  const modelSlot = ref(0)

  // Derived state
  const requestPending = computed(() => store.getters.requestPending)
  const applicationConfig = computed(
    () => store.getters.applicationConfig as ApplicationConfig | null,
  )
  const t5Configured = computed(
    () =>
      getConfiguredSlot(
        applicationConfig.value?.featureSlots?.t5EncoderSlot,
        modelsList.value.length,
      ) !== undefined,
  )
  const messages = computed(() => store.getters.chatList)
  const chatCount = computed(() => store.getters.chatCount)

  const systemMessage = computed(() => store.getters.systemMessage)
  const scratchPad = computed(() => store.getters.scratchPad)

  const contextSize = computed(() => store.getters.contextSize)
  const batchSize = computed(() => store.getters.batchSize)
  const uBatchSize = computed(() => store.getters.uBatchSize)
  const maxTokens = computed(() => store.getters.maxTokens)
  const softLimit = computed(() => store.getters.softLimit)
  const softLimitPenalty = computed(() => store.getters.softLimitPenalty)

  const dryAllowedLength = computed(() => store.getters.dryAllowedLength)
  const dryBase = computed(() => store.getters.dryBase)
  const dryMultiplier = computed(() => store.getters.dryMultiplier)
  const dryPenaltyLastN = computed(() => store.getters.dryPenaltyLastN)
  const dynamicTemperature = computed(() => store.getters.dynamicTemperature)
  const freqPenalty = computed(() => store.getters.freqPenalty)
  const minP = computed(() => store.getters.minP)
  const topK = computed(() => store.getters.topK)
  const bannedPhrases = computed(() => store.getters.bannedPhrases)
  const penaltyLastN = computed(() => store.getters.penaltyLastN)
  const presencePenalty = computed(() => store.getters.presencePenalty)
  const repeatPenalty = computed(() => store.getters.repeatPenalty)
  const rngSeed = computed(() => store.getters.rngSeed)
  const temperature = computed(() => store.getters.temperature)

  onMounted(async () => {
    store.dispatch(T.SET_APPLICATION_CONFIG_ACTION, null)
    try {
      const [config, configuredModels, loadedModelSlot] = await Promise.all([
        getApplicationConfig(),
        getModelsList(),
        getModelSlot(),
      ])
      store.dispatch(T.SET_APPLICATION_CONFIG_ACTION, config)
      modelsList.value = configuredModels
      modelSlot.value = loadedModelSlot
    } catch (error: unknown) {
      if (error instanceof Error) {
        showSnackbar(error.message, 'warning', 2500)
      }
    }
    updateTokenCount()
  })

  function constructRequest(): ChatParams {
    const generatedSystemMessage: ChatMessage = {
      role: 'system',
      content: systemMessage.value,
    }
    return {
      messages: [
        generatedSystemMessage,
        ...messages.value.map((message) => ({
          id: message.id,
          role: message.role,
          content: message.content,
        })),
      ],
      scratchPad: scratchPad.value,
      contextSize: contextSize.value,
      batchSize: batchSize.value,
      uBatchSize: uBatchSize.value,
      maxTokens: maxTokens.value,
      softLimit: softLimit.value,
      softLimitPenalty: softLimitPenalty.value,
      dryAllowedLength: dryAllowedLength.value,
      dryBase: dryBase.value,
      dryMultiplier: dryMultiplier.value,
      dryPenaltyLastN: dryPenaltyLastN.value,
      dynamicTemperature: dynamicTemperature.value,
      freqPenalty: freqPenalty.value,
      minP: minP.value,
      topK: topK.value,
      bannedPhrases: bannedPhrases.value,
      penaltyLastN: penaltyLastN.value,
      presencePenalty: presencePenalty.value,
      repeatPenalty: repeatPenalty.value,
      rngSeed: rngSeed.value,
      temperature: temperature.value,
    }
  }

  // Drawer
  function toggleDrawer() {
    drawer.value = !drawer.value
  }

  // System message
  function updateSystemMessage(value: string) {
    store.dispatch(T.SET_SYSTEM_MESSAGE_ACTION, value)
  }

  function updateIgnoreTopEmotion(value: boolean) {
    ignoreTopEmotion.value = value
    localStorage.setItem('ignoreTopEmotion', String(value))
  }

  // Model & Generation settings
  function updateContextSize(value: number) {
    store.dispatch(T.SET_CONTEXT_SIZE_ACTION, value)
  }

  function updateBatchSize(value: number) {
    store.dispatch(T.SET_BATCH_SIZE_ACTION, value)
  }

  function updateUBatchSize(value: number) {
    store.dispatch(T.SET_UBATCH_SIZE_ACTION, value)
  }

  function updateMaxTokens(value: number) {
    store.dispatch(T.SET_MAX_TOKENS_ACTION, value)
  }

  function updateSoftLimit(value: number) {
    store.dispatch(T.SET_SOFT_LIMIT_ACTION, value)
  }

  function updateSoftLimitPenalty(value: number) {
    store.dispatch(T.SET_SOFT_LIMIT_PENALTY_ACTION, value)
  }

  // Scratchpad
  function updateScratchPad(value: string) {
    store.dispatch(T.SET_SCRATCH_PAD_ACTION, value)
  }

  function updateDryAllowedLength(value: number) {
    store.dispatch(T.SET_DRY_ALLOWED_LENGTH_ACTION, value)
  }

  function updateDryBase(value: number) {
    store.dispatch(T.SET_DRY_BASE_ACTION, value)
  }

  function updateDryMultiplier(value: number) {
    store.dispatch(T.SET_DRY_MULTIPLIER_ACTION, value)
  }

  function updateDryPenaltyLastN(value: number) {
    store.dispatch(T.SET_DRY_PENALTY_LAST_N_ACTION, value)
  }

  function updateDynamicTemperature(value: number) {
    store.dispatch(T.SET_DYNAMIC_TEMPERATURE_ACTION, value)
  }

  function updateFreqPenalty(value: number) {
    store.dispatch(T.SET_FREQ_PENALTY_ACTION, value)
  }

  function updateMinP(value: number) {
    store.dispatch(T.SET_MIN_P_ACTION, value)
  }

  function updateTopK(value: number) {
    store.dispatch(T.SET_TOP_K_ACTION, value)
  }

  function updateBannedPhrases(value: string[]) {
    store.dispatch(T.SET_BANNED_PHRASES_ACTION, value)
  }

  function updatePenaltyLastN(value: number) {
    store.dispatch(T.SET_PENALTY_LAST_N_ACTION, value)
  }

  function updatePresencePenalty(value: number) {
    store.dispatch(T.SET_PRESENCE_PENALTY_ACTION, value)
  }

  function updateRepeatPenalty(value: number) {
    store.dispatch(T.SET_REPEAT_PENALTY_ACTION, value)
  }

  function updateRngSeed(value: number) {
    store.dispatch(T.SET_RNG_SEED_ACTION, value)
  }

  function updateTemperature(value: number) {
    store.dispatch(T.SET_TEMPERATURE_ACTION, value)
  }

  async function reloadModel(
    value: number,
    silent?: boolean,
    propagateError = false,
  ) {
    const managePendingState = requestPending.value <= 0
    if (managePendingState) {
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, 2)
    }
    try {
      await postReloadModel(value)
      modelSlot.value = value
      if (!silent) {
        showSnackbar(t('loadedModelMessage'), 'success', 2500)
      }
    } catch (error: unknown) {
      if (!propagateError && error instanceof Error) {
        showSnackbar(error?.message, 'warning', 2500)
      }
      if (propagateError) throw error
    } finally {
      if (managePendingState) {
        store.dispatch(T.SET_REQUEST_PENDING_ACTION, 0)
      }
    }
  }

  // Chat message operations
  async function sendMessage(text: string) {
    store.dispatch(T.ADD_MESSAGE_ACTION, {
      id: generateUniqueId(),
      role: 'user',
      content: text,
    })
    scrollToBottom('chat-messages')
    await doChatFlow()
    scrollToBottom('chat-messages')
  }

  function editMessage(id: number) {
    if (id !== null) {
      if (!editing?.value?.includes(id)) {
        editing.value.push(id)
      }
    }
  }

  function updateMessageContent({ id, content }) {
    store.dispatch(T.UPDATE_MESSAGE_ACTION, { id, content })
    if (id !== null) {
      const indexOfIndex = editing?.value?.indexOf(id)
      if (indexOfIndex !== -1) {
        editing?.value?.splice(indexOfIndex, 1)
      }
    }
    updateTokenCount()
  }

  function deleteMessage(id: number) {
    store.dispatch(T.DELETE_MESSAGE_ACTION, { id })
    if (id !== null) {
      const indexOfIndex = editing?.value?.indexOf(id)
      if (indexOfIndex !== -1) {
        editing?.value?.splice(indexOfIndex, 1)
      }
    }
    updateTokenCount()
  }

  async function updateTokenCount() {
    try {
      tokenCount.value = await postTokenCount(constructRequest())
    } catch (error: unknown) {
      if (error instanceof Error) {
        tokenCount.value = -1
      }
    }
  }

  async function doGetChatParamsLog(id: number) {
    const data: ChatParamsLog = await getChatParamsLog(id)
    store.dispatch(T.SET_STATE_FROM_REQUEST_ACTION, data.chatParams)
    updateTokenCount()
    showSnackbar(t('loadedStateMessage'), 'success', 2500)
  }

  async function doDeleteChatParamsLog(id: number) {
    await deleteChatParamsLog(id)
    for (const [, logArray] of chatParamsLogIdentifierMap.value.entries()) {
      const index = logArray.findIndex((item) => item.id === id)
      if (index !== -1) {
        logArray.splice(index, 1)
        break
      }
    }
  }

  async function doPostChatParamsLog() {
    const chatParamsLog: ChatParamsLog =
      await postChatParamsLog(constructRequest())
    chatParamsLogIdentifierMap.value
      .get(new Date().getFullYear())
      ?.push(chatParamsLog)
    showSnackbar(t('savedStateMessage'), 'success', 2500)
  }

  async function doGetChatParamsLogs(year: number) {
    if (!chatParamsLogIdentifierMap.value.has(year)) {
      const currentYear = await getChatParamsLogIdentifiers(year)
      chatParamsLogIdentifierMap.value.set(year, currentYear)
    }
  }

  function clearChat() {
    store.dispatch(T.CLEAR_CHAT_ACTION)
    tokenCount.value = 0
    showSnackbar(t('clearedStateMessage'), 'success', 2500)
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

  async function doChatFlow() {
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    isTyping.value = true
    const originalModelSlot = modelSlot.value
    let modelRestoreNeeded = false
    let shouldPlayBeep = false
    let shouldUpdateTokenCount = false

    try {
      const latestUserMessage = [...messages.value]
        .reverse()
        .find((message) => message.role === 'user')
      if (!latestUserMessage) {
        throw new Error('Add a user message before chatting.')
      }
      const config = applicationConfig.value
      if (!config) {
        throw new Error('Application configuration is not available yet.')
      }

      const assistantText = (
        await postCompletions(constructRequest(), forceNewContext.value)
      ).trim()
      if (!assistantText) {
        throw new Error('The chat model returned an empty response.')
      }
      shouldPlayBeep = true
      const ttsResult = await generateAssistantAudio(
        assistantText,
        config,
        () => {
          modelRestoreNeeded = true
        },
      )
      shouldUpdateTokenCount = true
      addAssistantMessage(assistantText, ttsResult?.emotion, ttsResult?.audio)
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
      if (modelRestoreNeeded) {
        try {
          await reloadModel(originalModelSlot, true, true)
        } catch (error: unknown) {
          const message =
            error instanceof Error
              ? error.message
              : 'Could not restore the selected model.'
          showSnackbar(
            `Could not restore the selected model: ${message}`,
            'error',
            3500,
          )
        }
      }
      isTyping.value = false
      store.dispatch(T.SET_REQUEST_PENDING_ACTION, false)
      if (shouldUpdateTokenCount) void updateTokenCount()
    }
  }

  async function generateAssistantAudio(
    assistantText: string,
    config: ApplicationConfig,
    onModelChange: () => void,
  ): Promise<TtsGenerationResult | null> {
    const modelCount = modelsList.value.length
    const ttsSlot = getConfiguredSlot(
      config.featureSlots?.ttsModelSlot,
      modelCount,
    )
    if (ttsSlot === undefined) return null

    const sentences = sanitizeParlerSentences(assistantText)
    if (sentences.length === 0) return null

    const bertSlot = getConfiguredSlot(
      config.featureSlots?.bertEncoderSlot,
      modelCount,
    )
    const t5Slot = getConfiguredSlot(
      config.featureSlots?.t5EncoderSlot,
      modelCount,
    )
    onModelChange()

    let emotion: GoEmotionClassifier | undefined
    let dominantEmotion = 'happy'
    let embeddings: number[][] | undefined
    const warnings: string[] = []
    const addSlotWarning = (
      slotName: string,
      error: unknown,
      fallback: string,
    ) => {
      const detail = getRequestErrorMessage(error, fallback)
      warnings.push(`${slotName}: ${detail}`)
    }

    if (bertSlot !== undefined) {
      try {
        await reloadModel(bertSlot, true, true)
        const bertRequest = constructRequest()
        bertRequest.messages = [{ role: 'user', content: assistantText }]
        const bertOutput = await postEncoder(bertRequest, {
          applyTemplate: false,
          withEmbeddings: true,
        })
        const bertEmbeddings = extractEncoderEmbeddings(bertOutput)
        emotion = await postClassifier(
          { embeddings: bertEmbeddings.embeddings },
          'bert-go-emotion',
        )
        dominantEmotion = getDominantEmotionTone(
          emotion,
          ignoreTopEmotion.value,
        )
      } catch (error: unknown) {
        emotion = undefined
        dominantEmotion = 'happy'
        addSlotWarning(
          'BERT GoEmotion unavailable; using the default happy voice',
          error,
          'No error details were returned.',
        )
      }
    }

    if (t5Slot !== undefined) {
      const descriptionTemplate =
        config.ttsDescription ??
        'Thomas speaks moderately slowly in a ${emotion} tone with emphasis and high quality audio.'
      const description = descriptionTemplate
        .replaceAll('\\${emotion}', dominantEmotion)
        .replaceAll('${emotion}', dominantEmotion)
      try {
        await reloadModel(t5Slot, true, true)
        const t5Request = constructRequest()
        t5Request.messages = [{ role: 'system', content: description }]
        const encoderOutput = await postEncoder(t5Request, {
          applyTemplate: false,
          withEmbeddings: true,
        })
        embeddings = extractEncoderEmbeddings(encoderOutput).embeddings
      } catch (error: unknown) {
        embeddings = undefined
        addSlotWarning(
          'T5 encoder unavailable; continuing without embeddings',
          error,
          'No error details were returned.',
        )
      }
    }

    const audio: string[] = []
    try {
      await reloadModel(ttsSlot, true, true)
      for (const sentence of sentences) {
        const ttsRequest = constructRequest()
        ttsRequest.messages = [{ role: 'user', content: sentence }]
        if (embeddings) ttsRequest.embeddings = embeddings
        if (config.ttsSettings?.contextLength != null) {
          ttsRequest.contextSize = config.ttsSettings.contextLength
        }
        if (config.ttsSettings?.temperature != null) {
          ttsRequest.temperature = config.ttsSettings.temperature
        }
        if (config.ttsSettings?.topK != null) {
          ttsRequest.topK = config.ttsSettings.topK
        }
        const audioPcm = await postTts(ttsRequest)
        audio.push(await blobToDataUrl(decodeParlerAudio(audioPcm)))
      }
    } catch (error: unknown) {
      audio.length = 0
      addSlotWarning(
        'Parler TTS unavailable; showing the response as text',
        error,
        'No error details were returned.',
      )
    }

    if (warnings.length > 0) {
      showSnackbar(warnings.join('. '), 'warning', 7000)
    }
    return audio.length > 0 ? { audio, emotion } : null
  }
</script>

<style scoped lang="scss">
  .container {
  }
</style>

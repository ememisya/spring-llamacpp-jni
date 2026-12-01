import { ActionContext } from 'vuex'
import * as T from './chat.types'
import {
  ChatMessage,
  ChatStoreState,
  ChatSettings,
  ChatParams,
  ChatState,
  ChatStateConfiguration,
  ModelEntry,
} from '@/types'

interface RestoredChatState {
  saved: ChatState
  modelId: number | null
}

function applyChatSettings(state: ChatStoreState, value: ChatSettings): void {
  state.batchSize = value.batchSize
  state.contextSize = value.contextSize
  state.uBatchSize = value.uBatchSize
  state.maxTokens = value.maxTokens
  state.softLimit = value.softLimit
  state.softLimitPenalty = value.softLimitPenalty
  state.dryAllowedLength = value.dryAllowedLength
  state.dryBase = value.dryBase
  state.dryMultiplier = value.dryMultiplier
  state.dryPenaltyLastN = value.dryPenaltyLastN
  state.dynamicTemperature = value.dynamicTemperature
  state.freqPenalty = value.freqPenalty
  state.minP = value.minP
  state.topK = value.topK > 0 ? Math.trunc(value.topK) : 50
  state.bannedPhrases = (value.bannedPhrases ?? [])
    .map((phrase) => phrase.trim())
    .filter(Boolean)
  state.penaltyLastN = value.penaltyLastN
  state.presencePenalty = value.presencePenalty
  state.repeatPenalty = value.repeatPenalty
  state.rngSeed = value.rngSeed
  state.temperature = value.temperature
}

function applyModelChatSettings(state: ChatStoreState, settings: ChatParams) {
  applyChatSettings(state, settings)
  state.systemMessage = settings.systemMessage ?? ''
  state.scratchPad = settings.scratchPad ?? ''
}

export const ChatStore = {
  // =========================
  // STATE (typed)
  // =========================
  state: (): ChatStoreState => ({
    models: [],
    selectedModelId: null,
    chatStateSettings: null,
    chatList: [],

    currentUserName: '',
    systemMessage: '',

    contextSize: 18432,
    batchSize: 4096,
    uBatchSize: 512,
    maxTokens: 512,
    bannedPhrases: [],
    softLimit: 340,
    softLimitPenalty: 5.0,
    requestPending: false,
    dryAllowedLength: 2,
    dryBase: 1.75,
    dryMultiplier: 0.523,
    dryPenaltyLastN: 512,
    dynamicTemperature: 0.1465,
    freqPenalty: 0.05,
    minP: 0.05,
    topK: 50,
    penaltyLastN: 64,
    presencePenalty: 0.023,
    repeatPenalty: 1.0543,
    rngSeed: 42,
    scratchPad: '',
    temperature: 0.8023,
  }),

  // =========================
  // GETTERS (typed)
  // =========================
  getters: {
    chatSettings(state: ChatStoreState): ChatSettings {
      return {
        scratchPad: state.scratchPad,
        contextSize: state.contextSize,
        batchSize: state.batchSize,
        uBatchSize: state.uBatchSize,
        maxTokens: state.maxTokens,
        softLimit: state.softLimit,
        softLimitPenalty: state.softLimitPenalty,
        dryAllowedLength: state.dryAllowedLength,
        dryBase: state.dryBase,
        dryMultiplier: state.dryMultiplier,
        dryPenaltyLastN: state.dryPenaltyLastN,
        dynamicTemperature: state.dynamicTemperature,
        freqPenalty: state.freqPenalty,
        minP: state.minP,
        topK: state.topK,
        bannedPhrases: state.bannedPhrases,
        penaltyLastN: state.penaltyLastN,
        presencePenalty: state.presencePenalty,
        repeatPenalty: state.repeatPenalty,
        rngSeed: state.rngSeed,
        temperature: state.temperature,
      }
    },

    chatCount(state: ChatStoreState): number {
      return state.chatList.length
    },

    chatList(state: ChatStoreState): ChatMessage[] {
      return state.chatList
    },

    systemMessage(state: ChatStoreState): string {
      return state.systemMessage
    },

    maxTokens(state: ChatStoreState): number {
      return state.maxTokens
    },

    softLimit(state: ChatStoreState): number {
      return state.softLimit
    },

    softLimitPenalty(state: ChatStoreState): number {
      return state.softLimitPenalty
    },

    dynamicTemperature(state: ChatStoreState): number {
      return state.dynamicTemperature
    },

    dryPenaltyLastN(state: ChatStoreState): number {
      return state.dryPenaltyLastN
    },

    dryMultiplier(state: ChatStoreState): number {
      return state.dryMultiplier
    },

    dryBase(state: ChatStoreState): number {
      return state.dryBase
    },

    dryAllowedLength(state: ChatStoreState): number {
      return state.dryAllowedLength
    },

    requestPending(state: ChatStoreState): boolean {
      return state.requestPending
    },

    uBatchSize(state: ChatStoreState): number {
      return state.uBatchSize
    },

    batchSize(state: ChatStoreState): number {
      return state.batchSize
    },

    contextSize(state: ChatStoreState): number {
      return state.contextSize
    },

    temperature(state: ChatStoreState): number {
      return state.temperature
    },

    scratchPad(state: ChatStoreState): string {
      return state.scratchPad
    },

    rngSeed(state: ChatStoreState): number {
      return state.rngSeed
    },

    repeatPenalty(state: ChatStoreState): number {
      return state.repeatPenalty
    },

    presencePenalty(state: ChatStoreState): number {
      return state.presencePenalty
    },

    penaltyLastN(state: ChatStoreState): number {
      return state.penaltyLastN
    },

    minP(state: ChatStoreState): number {
      return state.minP
    },

    topK(state: ChatStoreState): number {
      return state.topK
    },

    bannedPhrases(state: ChatStoreState): string[] {
      return state.bannedPhrases
    },

    freqPenalty(state: ChatStoreState): number {
      return state.freqPenalty
    },
  },

  // =========================
  // ACTIONS (typed)
  // =========================
  actions: {
    [T.DELETE_MESSAGE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      payload: { id: number | string },
    ): void {
      commit(T.DELETE_MESSAGE, payload)
    },

    [T.ADD_MESSAGE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      message: ChatMessage,
    ): void {
      commit(T.ADD_MESSAGE, message)
    },

    [T.UPDATE_MESSAGE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      payload: { id: number | string; content: string },
    ): void {
      commit(T.UPDATE_MESSAGE, payload)
    },

    [T.SET_REQUEST_PENDING_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: boolean,
    ): void {
      commit(T.SET_REQUEST_PENDING, value)
    },

    [T.SET_SYSTEM_MESSAGE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      message: string,
    ): void {
      commit(T.SET_SYSTEM_MESSAGE, message)
    },

    [T.SET_SCRATCH_PAD_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      scratchPad: string,
    ): void {
      commit(T.SET_SCRATCH_PAD, scratchPad)
    },

    [T.SET_STATE_FROM_REQUEST_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      request: RestoredChatState,
    ): void {
      commit(T.SET_STATE_FROM_REQUEST, request)
    },

    [T.SET_CONTEXT_SIZE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ): void {
      commit(T.SET_CONTEXT_SIZE, value)
    },

    [T.SET_BATCH_SIZE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ): void {
      commit(T.SET_BATCH_SIZE, value)
    },

    [T.SET_UBATCH_SIZE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ): void {
      commit(T.SET_UBATCH_SIZE, value)
    },

    [T.SET_MAX_TOKENS_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ): void {
      commit(T.SET_MAX_TOKENS, value)
    },

    [T.SET_SOFT_LIMIT_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ): void {
      commit(T.SET_SOFT_LIMIT, value)
    },

    [T.SET_SOFT_LIMIT_PENALTY_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ): void {
      commit(T.SET_SOFT_LIMIT_PENALTY, value)
    },

    [T.CLEAR_CHAT_ACTION]({
      commit,
    }: ActionContext<ChatStoreState, ChatStoreState>): void {
      commit(T.CLEAR_CHAT)
    },
    [T.SET_DRY_ALLOWED_LENGTH_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_DRY_ALLOWED_LENGTH, value)
    },

    [T.SET_DRY_BASE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_DRY_BASE, value)
    },

    [T.SET_DRY_MULTIPLIER_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_DRY_MULTIPLIER, value)
    },

    [T.SET_DRY_PENALTY_LAST_N_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_DRY_PENALTY_LAST_N, value)
    },

    [T.SET_DYNAMIC_TEMPERATURE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_DYNAMIC_TEMPERATURE, value)
    },

    [T.SET_FREQ_PENALTY_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_FREQ_PENALTY, value)
    },

    [T.SET_MIN_P_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_MIN_P, value)
    },

    [T.SET_TOP_K_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_TOP_K, value)
    },

    [T.SET_BANNED_PHRASES_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: string[],
    ): void {
      commit(T.SET_BANNED_PHRASES, value)
    },

    [T.SET_PENALTY_LAST_N_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_PENALTY_LAST_N, value)
    },

    [T.SET_PRESENCE_PENALTY_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_PRESENCE_PENALTY, value)
    },

    [T.SET_REPEAT_PENALTY_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_REPEAT_PENALTY, value)
    },

    [T.SET_RNG_SEED_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_RNG_SEED, value)
    },

    [T.SET_TEMPERATURE_ACTION](
      { commit }: ActionContext<ChatStoreState, ChatStoreState>,
      value: number,
    ) {
      commit(T.SET_TEMPERATURE, value)
    },
  },

  // =========================
  // MUTATIONS (typed)
  // =========================
  mutations: {
    [T.SET_DRY_ALLOWED_LENGTH](state: ChatStoreState, value: number) {
      state.dryAllowedLength = value
    },

    [T.SET_DRY_BASE](state: ChatStoreState, value: number) {
      state.dryBase = value
    },

    [T.SET_DRY_MULTIPLIER](state: ChatStoreState, value: number) {
      state.dryMultiplier = value
    },

    [T.SET_DRY_PENALTY_LAST_N](state: ChatStoreState, value: number) {
      state.dryPenaltyLastN = value
    },

    [T.SET_DYNAMIC_TEMPERATURE](state: ChatStoreState, value: number) {
      state.dynamicTemperature = value
    },

    [T.SET_FREQ_PENALTY](state: ChatStoreState, value: number) {
      state.freqPenalty = value
    },

    [T.SET_MIN_P](state: ChatStoreState, value: number) {
      state.minP = value
    },

    [T.SET_TOP_K](state: ChatStoreState, value: number) {
      state.topK = Math.max(1, Math.trunc(value))
    },

    [T.SET_BANNED_PHRASES](state: ChatStoreState, value: string[]) {
      state.bannedPhrases = value.map((phrase) => phrase.trim()).filter(Boolean)
    },

    [T.SET_PENALTY_LAST_N](state: ChatStoreState, value: number) {
      state.penaltyLastN = value
    },

    [T.SET_PRESENCE_PENALTY](state: ChatStoreState, value: number) {
      state.presencePenalty = value
    },

    [T.SET_REPEAT_PENALTY](state: ChatStoreState, value: number) {
      state.repeatPenalty = value
    },

    [T.SET_RNG_SEED](state: ChatStoreState, value: number) {
      state.rngSeed = value
    },

    [T.SET_TEMPERATURE](state: ChatStoreState, value: number) {
      state.temperature = value
    },

    [T.ADD_MESSAGE](state: ChatStoreState, message: ChatMessage): void {
      state.chatList.push(message)
    },

    [T.RESTORE_MESSAGE_AUDIO](
      state: ChatStoreState,
      tracks: ReadonlyMap<
        NonNullable<ChatMessage['id']>,
        NonNullable<ChatMessage['audio']>
      >,
    ): void {
      for (const message of state.chatList) {
        if (message.id == null) continue
        const audio = tracks.get(message.id)
        if (audio) message.audio = audio
      }
    },

    [T.DELETE_MESSAGE](
      state: ChatStoreState,
      payload: { id: number | string },
    ): void {
      const { id } = payload
      const indexOfIndex = state.chatList.findIndex((m) => m.id === id)
      if (indexOfIndex !== -1) {
        state.chatList.splice(indexOfIndex, 1)
      }
    },

    [T.UPDATE_MESSAGE](
      state: ChatStoreState,
      payload: { id: number | string; content: string },
    ): void {
      const msg = state.chatList.find((m) => m.id === payload.id)
      if (msg) msg.content = payload.content
    },

    [T.SET_REQUEST_PENDING](state: ChatStoreState, value: boolean): void {
      state.requestPending = value
    },

    [T.SET_SYSTEM_MESSAGE](state: ChatStoreState, message: string): void {
      state.systemMessage = message
    },

    [T.SET_SCRATCH_PAD](state: ChatStoreState, scratchPad: string): void {
      state.scratchPad = scratchPad
    },

    [T.SET_CONTEXT_SIZE](state: ChatStoreState, value: number): void {
      state.contextSize = value
    },

    [T.SET_BATCH_SIZE](state: ChatStoreState, value: number): void {
      state.batchSize = value
    },

    [T.SET_UBATCH_SIZE](state: ChatStoreState, value: number): void {
      state.uBatchSize = value
    },

    [T.SET_MAX_TOKENS](state: ChatStoreState, value: number): void {
      state.maxTokens = value
    },

    [T.SET_SOFT_LIMIT](state: ChatStoreState, value: number): void {
      state.softLimit = value
    },

    [T.SET_SOFT_LIMIT_PENALTY](state: ChatStoreState, value: number): void {
      state.softLimitPenalty = value
    },

    [T.SET_CHAT_SETTINGS](
      state: ChatStoreState,
      {
        modelId,
        settings,
        fromCatalog,
      }: {
        modelId: number | null
        settings: ChatParams
        fromCatalog?: boolean
      },
    ): void {
      if (fromCatalog) state.chatStateSettings = null
      if (state.chatStateSettings && modelId !== null) {
        state.chatStateSettings.modelChatParams[modelId] = settings
      }
      state.selectedModelId = modelId
      applyModelChatSettings(state, settings)
    },

    [T.SET_CHAT_STATE_CONFIGURATION](
      state: ChatStoreState,
      changes: ChatStateConfiguration,
    ): void {
      if (state.chatStateSettings) {
        Object.assign(state.chatStateSettings.configuration, changes)
      }
    },

    [T.SET_MODEL_CHAT_PARAMS](
      state: ChatStoreState,
      { modelId, settings }: { modelId: number; settings: ChatParams },
    ): void {
      if (state.chatStateSettings) {
        state.chatStateSettings.modelChatParams[modelId] = settings
      }
      if (state.selectedModelId === modelId) {
        applyModelChatSettings(state, settings)
      }
    },

    [T.SET_MODELS](state: ChatStoreState, models: ModelEntry[]): void {
      state.models = models
    },

    [T.SET_SELECTED_MODEL](state: ChatStoreState, id: number | null): void {
      state.selectedModelId = id
    },

    [T.SET_STATE_FROM_REQUEST](
      state: ChatStoreState,
      { saved, modelId }: RestoredChatState,
    ): void {
      const modelChatParams = { ...saved.modelChatParams }
      const active = {
        ...saved.chatParams,
        systemMessage:
          saved.chatParams.systemMessage ??
          saved.messages.find((message) => message.role === 'system')
            ?.content ??
          '',
      }
      const settings =
        modelId !== null && modelId !== saved.chatParams.modelEntryId
          ? (modelChatParams[modelId] ?? active)
          : active
      if (modelId !== null) modelChatParams[modelId] = settings
      if (saved.modelEntries && saved.configuration) {
        state.models = saved.modelEntries
        state.chatStateSettings = null
      } else {
        state.chatStateSettings = {
          modelChatParams,
          configuration: { ...saved.configuration },
        }
      }
      state.selectedModelId = modelId
      applyModelChatSettings(state, settings)
      state.chatList = saved.messages.filter(
        (message) => message.role !== 'system',
      )
    },

    [T.CLEAR_CHAT](state: ChatStoreState): void {
      state.chatList = []
    },
  },
}

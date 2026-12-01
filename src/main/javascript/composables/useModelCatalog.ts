import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useStore } from 'vuex'
import { getChatFlow, putChatFlow } from '@/api/chat-flow'
import {
  getChatParams,
  getFeatureSlots,
  postLoad,
  putFeatureSlots,
} from '@/api/model-entry'
import { key } from '@/store'
import * as T from '@/store/chat.types'
import type {
  ChatFlow,
  ChatParams,
  ChatSettings,
  ChatTextSettings,
  ModelChatSettings,
  ModelEntry,
  FeatureSlots,
} from '@/types'
import { getRequestErrorMessage } from '@/utils/request'
import { useModelSettingsAutosave } from './useModelSettingsAutosave'
import { showSnackbar } from './useSnackbar'

export function useModelCatalog(onModelChanged: () => void) {
  const { t } = useI18n()
  const store = useStore(key)
  const models = computed(() => store.state.models)
  const chatModels = computed(() =>
    models.value.filter((entry) => entry.purpose === 'CHAT'),
  )
  const registeredBertId = computed(
    () =>
      models.value.find((entry) => entry.purpose === 'BERT_ENCODER')?.id ??
      null,
  )
  const chatFlowAvailable = computed(
    () => registeredBertId.value !== null && chatModels.value.length > 1,
  )
  const selectedModelId = computed(() => store.state.selectedModelId)
  const chatModelId = computed(() => preferredChatModel(selectedModelId.value))
  const chatSettings = computed<ChatSettings>(() => store.getters.chatSettings)
  const loadingModelSettings = ref(false)
  const featureSlots = ref<FeatureSlots | null>(null)

  const { queueSave, waitForSave, waitForSaves } = useModelSettingsAutosave(
    (error) => {
      showSnackbar(
        getRequestErrorMessage(error, t('saveModelDefaultsFailed')),
        'warning',
        3500,
      )
    },
  )

  const modelSettings = computed<ModelChatSettings>(() => ({
    ...chatSettings.value,
    systemMessage: store.state.systemMessage,
  }))

  const chatTextSettings = computed<ChatTextSettings>({
    get: () => ({
      systemMessage: store.state.systemMessage,
      scratchPad: store.state.scratchPad,
    }),
    set: (settings) => {
      if (loadingModelSettings.value) return
      const current = chatTextSettings.value
      if (
        settings.systemMessage === current.systemMessage &&
        settings.scratchPad === current.scratchPad
      )
        return

      const id = selectedModelId.value
      const next = { ...modelSettings.value, ...settings }
      store.commit(T.SET_CHAT_SETTINGS, { modelId: id, settings: next })
      if (
        !store.state.chatStateSettings &&
        id !== null &&
        id === chatModelId.value
      ) {
        queueSave(id, { ...next, bannedPhrases: [...next.bannedPhrases] })
      }
    },
  })

  async function readModelSettings(id: number, fromCatalog = false) {
    const saved =
      !fromCatalog && store.state.chatStateSettings?.modelChatParams[id]
    if (saved) return saved
    await waitForSave(id)
    return getChatParams(id)
  }

  async function saveRegisteredModelSettings(id: number, settings: ChatParams) {
    const updated = { ...settings, bannedPhrases: [...settings.bannedPhrases] }
    if (id === selectedModelId.value) {
      updated.systemMessage = store.state.systemMessage
      updated.scratchPad = store.state.scratchPad
    }
    store.commit(T.SET_MODEL_CHAT_PARAMS, { modelId: id, settings: updated })
    if (!store.state.chatStateSettings) {
      queueSave(id, updated)
      await waitForSave(id)
    }
  }

  function preferredChatModel(preferredId: number | null): number | null {
    return (
      chatModels.value.find((entry) => entry.id === preferredId)?.id ??
      chatModels.value[0]?.id ??
      null
    )
  }

  async function refreshFeatureSlots(): Promise<FeatureSlots> {
    const saved = store.state.chatStateSettings?.configuration.featureSlots
    featureSlots.value = saved
      ? {
          bertModelId: availableSlot(saved.bertModelId, 'BERT_ENCODER'),
          t5ModelId: availableSlot(saved.t5ModelId, 'T5_ENCODER'),
          ttsModelId: availableSlot(saved.ttsModelId, 'TTS'),
        }
      : await getFeatureSlots()
    return featureSlots.value
  }

  function availableSlot(
    id: number | null,
    purpose: ModelEntry['purpose'],
  ): number | null {
    return models.value.some(
      (model) => model.id === id && model.purpose === purpose,
    )
      ? id
      : null
  }

  async function saveFeatureSlots(slots: FeatureSlots): Promise<FeatureSlots> {
    if (store.state.chatStateSettings) {
      store.commit(T.SET_CHAT_STATE_CONFIGURATION, {
        featureSlots: { ...slots },
      })
      return refreshFeatureSlots()
    }
    const saved = await putFeatureSlots(slots)
    featureSlots.value = saved
    return saved
  }

  function readChatFlow(): Promise<ChatFlow> {
    const rules = store.state.chatStateSettings?.configuration.chatFlow
    return rules ? Promise.resolve(rules) : getChatFlow()
  }

  async function saveChatFlow(rules: ChatFlow) {
    if (store.state.chatStateSettings) {
      store.commit(T.SET_CHAT_STATE_CONFIGURATION, { chatFlow: rules })
    } else {
      await putChatFlow(rules)
    }
  }

  async function applyModelSettings(
    id: number | null,
    { load = false, fromCatalog = false } = {},
  ) {
    loadingModelSettings.value = true
    try {
      if (id === null && !fromCatalog) {
        store.commit(T.SET_SELECTED_MODEL, null)
        return
      }
      const settings =
        id === null
          ? modelSettings.value
          : await readModelSettings(id, fromCatalog)
      if (load && id !== null) await postLoad(id)
      store.commit(T.SET_CHAT_SETTINGS, { modelId: id, settings, fromCatalog })
    } finally {
      loadingModelSettings.value = false
    }
  }

  async function selectModel(id: number) {
    if (store.state.requestPending) return
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    try {
      await applyModelSettings(id, { load: true })
      showSnackbar(t('loadedModelMessage'), 'success', 2500)
      onModelChanged()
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

  function onEntrySaved(entry: ModelEntry) {
    const entries = [...models.value]
    const index = entries.findIndex((model) => model.id === entry.id)
    if (index === -1) entries.push(entry)
    else entries[index] = entry
    return updateCatalog(entries, t('savedModelEntryMessage'))
  }

  function onEntryDeleted(id: number) {
    const entries = models.value.filter((model) => model.id !== id)
    return updateCatalog(entries, t('deletedModelEntryMessage'))
  }

  async function updateCatalog(entries: ModelEntry[], success: string) {
    store.commit(T.SET_MODELS, entries)
    void refreshFeatureSlots().catch(() => undefined)
    store.dispatch(T.SET_REQUEST_PENDING_ACTION, true)
    try {
      const nextId = preferredChatModel(selectedModelId.value)
      if (nextId !== selectedModelId.value) {
        store.commit(T.SET_SELECTED_MODEL, null)
        await applyModelSettings(nextId)
      }
      showSnackbar(success, 'success', 2500)
      onModelChanged()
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

  return {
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
  }
}

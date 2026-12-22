import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  getChatParams,
  getModelEntries,
  getSelection,
  postLoad,
} from '@/api/model-entry'
import i18n from '@/plugins/i18n'
import type { ChatSettings, ChatTextSettings, ModelChatSettings } from '@/types'
import type { ChatParams, ModelEntry } from '@/domain'
import type { ChatStateView } from '@/model'
import { getRequestErrorMessage } from '@/utils/request'
import { useModelSettingsAutosave } from '@/composables/useModelSettingsAutosave'
import { showSnackbar } from '@/composables/useSnackbar'
import { useChatStore } from './chatStore'

export const useModelCatalogStore = defineStore('modelCatalog', () => {
  const { t } = i18n.global
  const chat = useChatStore()
  const models = ref<ModelEntry[]>([])
  const selectedModelId = ref<number | null>(null)
  const summaryModelId = ref<number | null>(null)
  const modelSettings = ref<ModelChatSettings>({
    systemMessage: '',
    scratchPad: '',
    contextSize: 18432,
    batchSize: 4096,
    uBatchSize: 512,
    maxTokens: 512,
    bannedPhrases: [],
    softLimit: 340,
    softLimitPenalty: 5.0,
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
    temperature: 0.8023,
  })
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
  const chatModelId = computed(() => preferredChatModel(selectedModelId.value))
  const chatSettings = computed<ChatSettings>(() => {
    const settings: ChatSettings & { systemMessage?: string } = {
      ...modelSettings.value,
    }
    delete settings.systemMessage
    return settings
  })
  const loadingModelSettings = ref(false)
  let applyingModel: {
    id: number
    editedSettings?: Partial<ChatParams>
  } | null = null

  const { queueSave, waitForSave, waitForSaves } = useModelSettingsAutosave(
    (error) => {
      showSnackbar(
        getRequestErrorMessage(error, t('saveModelDefaultsFailed')),
        'warning',
        3500,
      )
    },
  )

  const chatTextSettings = computed<ChatTextSettings>({
    get: () => ({
      systemMessage: modelSettings.value.systemMessage,
      scratchPad: modelSettings.value.scratchPad,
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
      modelSettings.value = next
      if (id !== null && id === chatModelId.value) {
        queueSave(id, {
          ...(settings.systemMessage !== current.systemMessage && {
            systemMessage: settings.systemMessage,
          }),
          ...(settings.scratchPad !== current.scratchPad && {
            scratchPad: settings.scratchPad,
          }),
        })
      }
    },
  })

  function setWorkingSettings(settings: ChatParams): void {
    modelSettings.value = {
      systemMessage: settings.systemMessage ?? '',
      scratchPad: settings.scratchPad ?? '',
      batchSize: settings.batchSize,
      contextSize: settings.contextSize,
      uBatchSize: settings.uBatchSize,
      maxTokens: settings.maxTokens,
      softLimit: settings.softLimit,
      softLimitPenalty: settings.softLimitPenalty,
      dryAllowedLength: settings.dryAllowedLength,
      dryBase: settings.dryBase,
      dryMultiplier: settings.dryMultiplier,
      dryPenaltyLastN: settings.dryPenaltyLastN,
      dynamicTemperature: settings.dynamicTemperature,
      freqPenalty: settings.freqPenalty,
      minP: settings.minP,
      topK: settings.topK > 0 ? Math.trunc(settings.topK) : 50,
      bannedPhrases: (settings.bannedPhrases ?? [])
        .map((phrase) => phrase.trim())
        .filter(Boolean),
      penaltyLastN: settings.penaltyLastN,
      presencePenalty: settings.presencePenalty,
      repeatPenalty: settings.repeatPenalty,
      rngSeed: settings.rngSeed,
      temperature: settings.temperature,
    }
  }

  function restoreCatalog(saved: ChatStateView): void {
    models.value = saved.modelEntries
    summaryModelId.value = saved.configuration.featureSlots.summaryModelId
    const id = preferredChatModel(saved.modelEntryId)
    selectedModelId.value = id
    const profile =
      id === null
        ? saved.chatParams
        : (saved.modelChatParams[id] ?? saved.chatParams)
    setWorkingSettings(profile)
  }

  async function readModelSettings(id: number): Promise<ChatParams> {
    await waitForSave(id)
    return getChatParams(id)
  }

  async function saveRegisteredModelSettings(
    id: number,
    changes: Partial<ChatParams>,
  ): Promise<void> {
    if (applyingModel?.id === id) {
      applyingModel.editedSettings = {
        ...applyingModel.editedSettings,
        ...changes,
      }
    }
    if (id === selectedModelId.value) {
      setWorkingSettings({ ...modelSettings.value, ...changes })
    }
    queueSave(id, changes)
    await waitForSave(id, true)
  }

  function preferredChatModel(preferredId: number | null): number | null {
    return (
      chatModels.value.find((entry) => entry.id === preferredId)?.id ??
      chatModels.value[0]?.id ??
      null
    )
  }

  async function loadCatalog(
    previousId: number | null,
    signal: AbortSignal,
  ): Promise<void> {
    const [entries, selection] = await Promise.all([
      getModelEntries(),
      getSelection(),
    ])
    signal.throwIfAborted()
    models.value = entries
    const locallySelected = chatModels.value.some(({ id }) => id === previousId)
    await applyModelSettings(
      preferredChatModel(locallySelected ? previousId : selection.modelEntryId),
    )
  }

  async function applyModelSettings(
    id: number | null,
    { load = false }: { load?: boolean } = {},
  ): Promise<void> {
    loadingModelSettings.value = true
    try {
      if (id === null) {
        selectedModelId.value = null
        return
      }
      const applying: NonNullable<typeof applyingModel> = { id }
      applyingModel = applying
      const settings = await readModelSettings(id)
      if (load) await postLoad(id)
      selectedModelId.value = id
      setWorkingSettings({ ...settings, ...applying.editedSettings })
    } finally {
      applyingModel = null
      loadingModelSettings.value = false
    }
  }

  async function selectModel(id: number): Promise<void> {
    if (chat.requestPending) return
    chat.requestPending = true
    try {
      await applyModelSettings(id, { load: true })
      showSnackbar(t('loadedModelMessage'), 'success', 2500)
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('loadModelSettingsFailed')),
        'warning',
        3500,
      )
    } finally {
      chat.requestPending = false
    }
  }

  function onEntrySaved(entry: ModelEntry): Promise<void> {
    const entries = [...models.value]
    const index = entries.findIndex((model) => model.id === entry.id)
    if (index === -1) entries.push(entry)
    else entries[index] = entry
    return updateCatalog(entries, t('savedModelEntryMessage'))
  }

  function onParamsSaved(entry: ModelEntry): void {
    models.value = models.value.map((model) =>
      model.id === entry.id ? entry : model,
    )
  }

  function onEntryDeleted(id: number): Promise<void> {
    const entries = models.value.filter((model) => model.id !== id)
    return updateCatalog(entries, t('deletedModelEntryMessage'))
  }

  async function updateCatalog(
    entries: ModelEntry[],
    success: string,
  ): Promise<void> {
    models.value = entries
    chat.requestPending = true
    try {
      const nextId = preferredChatModel(selectedModelId.value)
      if (nextId !== selectedModelId.value) {
        selectedModelId.value = null
        await applyModelSettings(nextId)
      }
      showSnackbar(success, 'success', 2500)
    } catch (error: unknown) {
      showSnackbar(
        getRequestErrorMessage(error, t('loadModelSettingsFailed')),
        'warning',
        3500,
      )
    } finally {
      chat.requestPending = false
    }
  }

  return {
    models,
    restoreCatalog,
    chatModels,
    registeredBertId,
    chatFlowAvailable,
    selectedModelId,
    summaryModelId,
    chatModelId,
    chatSettings,
    modelSettings,
    chatTextSettings,
    readModelSettings,
    saveRegisteredModelSettings,
    loadingModelSettings,
    loadCatalog,
    applyModelSettings,
    waitForSaves,
    selectModel,
    onEntrySaved,
    onParamsSaved,
    onEntryDeleted,
  }
})

import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ChatParams, TtsParams } from '@/domain'
import type { ChatMessageId } from '@/types'
import { useModelCatalogStore } from '@/store/modelCatalogStore'
import { patchModelEntry } from '@/api/model-entry'
import type { ChatTurnStep, EncoderContextLimit } from '@/utils/chat-inference'
import { saveChatTurn, type ChatTurn } from '@/utils/chat-turn'
import { growEncoderContext } from '@/utils/model-profile'
import { replaceFields } from '@/utils/json-patch'
import { getRequestErrorMessage } from '@/utils/request'

// A standalone speech request must never resume as a new chat completion.
export interface MessageSpeech {
  messageId: ChatMessageId
  controller: AbortController
  encoderChoices?: ChatTurn['encoderChoices']
}
export type SpeechTask = ChatTurn | MessageSpeech

export function useInferenceDialogs() {
  const { t } = useI18n()
  const catalog = useModelCatalogStore()
  const encoderLimit = ref<
    | (EncoderContextLimit & {
        model: string
        saving: boolean
        error?: string
        choose: (choice: 'grow' | 'truncate' | 'skip') => void
      })
    | null
  >(null)
  const speechMemory = ref<{
    model: string
    contexts: number
    saving: boolean
    error?: string
    retry: (count: number) => Promise<void>
  } | null>(null)
  function chooseEncoderInput(
    limit: EncoderContextLimit,
    modelId: number,
    settings: ChatParams,
    turn: SpeechTask,
    step: ChatTurnStep,
  ): Promise<'retry' | 'skip'> {
    const { signal } = step
    signal.throwIfAborted()
    return new Promise((resolve, reject) => {
      const finish = () => {
        signal.removeEventListener('abort', abort)
        encoderLimit.value = null
      }
      const abort = () => {
        finish()
        reject(signal.reason)
      }
      signal.addEventListener('abort', abort, { once: true })
      encoderLimit.value = {
        ...limit,
        model:
          catalog.models.find(({ id }) => id === modelId)?.label ??
          String(modelId),
        saving: false,
        choose: async (choice) => {
          const dialog = encoderLimit.value
          if (!dialog || dialog.saving || signal.aborted) return
          if (choice === 'grow') {
            if (
              limit.modelContextSize > 0 &&
              limit.promptTokens > limit.modelContextSize
            )
              return
            dialog.saving = true
            delete dialog.error
            try {
              const size = await growEncoderContext(
                modelId,
                limit.promptTokens,
                signal,
              )
              signal.throwIfAborted()
              settings.contextSize = size
            } catch (error) {
              if (signal.aborted) return
              dialog.error = getRequestErrorMessage(
                error,
                t('loadModelSettingsFailed'),
              )
              dialog.saving = false
              return
            }
          } else {
            turn.encoderChoices ??= {}
            turn.encoderChoices[step.index ?? 0] = choice
          }
          if ('modelId' in turn) saveChatTurn(turn)
          finish()
          resolve(choice === 'skip' ? 'skip' : 'retry')
        },
      }
    })
  }

  function lowerSpeechConcurrency(
    model: string,
    contexts: number,
    modelId: number,
    settings: TtsParams,
    turn: SpeechTask,
    signal: AbortSignal,
  ): Promise<void> {
    signal.throwIfAborted()
    return new Promise((resolve, reject) => {
      const finish = () => {
        signal.removeEventListener('abort', abort)
        speechMemory.value = null
      }
      const abort = () => {
        finish()
        reject(signal.reason)
      }
      signal.addEventListener('abort', abort, { once: true })
      speechMemory.value = {
        model,
        contexts,
        saving: false,
        retry: async (count) => {
          const choice = speechMemory.value
          if (!choice || choice.saving || signal.aborted) return
          choice.saving = true
          delete choice.error
          try {
            const updated = await patchModelEntry(
              modelId,
              replaceFields(
                {
                  concurrentContexts: count,
                  gpuMemoryBudgetMiB: null,
                },
                '/ttsParams',
              ),
              { signal },
            )
            signal.throwIfAborted()
            settings.concurrentContexts =
              updated.ttsParams?.concurrentContexts ?? count
            settings.gpuMemoryBudgetMiB = null
            catalog.onParamsSaved(updated)
            if ('modelId' in turn) saveChatTurn(turn)
            finish()
            resolve()
          } catch (error) {
            if (signal.aborted) return
            choice.error = getRequestErrorMessage(
              error,
              t('saveSpeechConcurrencyFailed'),
            )
            choice.saving = false
          }
        },
      }
    })
  }

  return {
    encoderLimit,
    speechMemory,
    chooseEncoderInput,
    lowerSpeechConcurrency,
  }
}

import type { ChatParams } from '@/domain/chat-params'
import type { SummaryParams, TtsParams } from '@/domain'

type OptionalSettings = Exclude<
  {
    [Field in keyof ChatParams]: undefined extends ChatParams[Field]
      ? Field
      : never
  }[keyof ChatParams],
  undefined
>

export type ChatSettings = Omit<ChatParams, OptionalSettings>
export type ModelChatSettings = ChatSettings & { systemMessage: string }
export type ChatTextSettings = Pick<
  ModelChatSettings,
  'systemMessage' | 'scratchPad'
>

export const DEFAULT_PARLER_PLAY_STEPS = 10
export const DEFAULT_SUMMARY_PARAMS: SummaryParams = {
  lastUserMessage: null,
  role: 'user',
  triggerPercent: 75,
  batchPercent: 25,
  includePrevious: true,
}
export const DEFAULT_TTS_PARAMS: TtsParams = {
  concurrentContexts: 2,
  streamGeneration: false,
  playSteps: null,
  stride: null,
  repeatPenalty: 1,
  gpuMemoryBudgetMiB: null,
}

import type { ChatParams } from '@/domain/chat-params'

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
export const DEFAULT_TTS_CONCURRENT_CONTEXTS = 2

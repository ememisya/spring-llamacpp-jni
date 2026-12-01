import type { ChatFlow } from './chat-flow'

export type ChatMessageRole = 'user' | 'assistant' | 'system'
export type ChatMessageId = string | number

export interface ChatStateIdentifier {
  id: number
  timestamp: string
}

export type ChatStateIdentifierMap = Map<number, ChatStateIdentifier[]>

export interface ChatMessage {
  content: string
  role: ChatMessageRole
  id?: ChatMessageId
  emotion?: GoEmotionClassifier
  audio?: string | string[]
}

export const GO_EMOTION_CATEGORIES = [
  'admiration',
  'amusement',
  'anger',
  'annoyance',
  'approval',
  'caring',
  'confusion',
  'curiosity',
  'desire',
  'disappointment',
  'disapproval',
  'disgust',
  'embarrassment',
  'excitement',
  'fear',
  'gratitude',
  'grief',
  'joy',
  'love',
  'nervousness',
  'optimism',
  'pride',
  'realization',
  'relief',
  'remorse',
  'sadness',
  'surprise',
  'neutral',
] as const

export type GoEmotionCategory = (typeof GO_EMOTION_CATEGORIES)[number]
export type GoEmotionClassifier = Record<GoEmotionCategory, number>

export interface ChatState extends ChatStateIdentifier {
  modelEntryId?: number | null
  chatParams: ChatParams
  modelEntries?: ModelEntry[]
  modelChatParams?: ModelChatParams
  configuration?: ChatStateConfiguration | null
  messages: ChatMessage[]
}

export type ModelChatParams = Partial<Record<number, ChatParams>>

export interface ChatStateConfiguration {
  featureSlots?: FeatureSlots
  chatFlow?: ChatFlow
}

export interface SaveChatStateRequest {
  modelEntryId: number | null
  chatParams: ModelChatSettings
  modelChatParams?: ModelChatParams
  configuration?: ChatStateConfiguration
  messages: ChatMessage[]
}

export type ModelPurpose = 'CHAT' | 'BERT_ENCODER' | 'T5_ENCODER' | 'TTS'

export interface ModelEntryRequest {
  label: string
  path: string
  gpuLayers: number
  purpose: ModelPurpose
}

export interface ModelEntry extends ModelEntryRequest {
  id: number
}

export interface FeatureSlots {
  bertModelId: number | null
  t5ModelId: number | null
  ttsModelId: number | null
}

export interface EncoderEmbeddings {
  n_tokens: number
  n_embd: number
  embeddings: number[][]
}

/** Encoder-only models return embeddings in result; encoder-decoder models return text there. */
export interface EncoderResponse {
  result: string | EncoderEmbeddings
  n_tokens?: number
  n_embd?: number
  embeddings?: number[][]
}

export interface ClassifierRequest {
  embeddings: number[][]
}

export interface ChatSettings {
  batchSize: number
  contextSize: number
  dryAllowedLength: number
  dryBase: number
  dryMultiplier: number
  dryPenaltyLastN: number
  dynamicTemperature: number
  freqPenalty: number
  maxTokens: number
  bannedPhrases: string[]
  minP: number
  topK: number
  penaltyLastN: number
  presencePenalty: number
  repeatPenalty: number
  rngSeed: number
  scratchPad: string
  softLimit: number
  softLimitPenalty: number
  temperature: number
  uBatchSize: number
}

export interface ModelChatSettings extends ChatSettings {
  systemMessage: string
}

export type ChatTextSettings = Pick<
  ModelChatSettings,
  'systemMessage' | 'scratchPad'
>

export interface ChatParams extends ChatSettings {
  systemMessage?: string | null
  ttsDescription?: string | null
  id?: number | null
  modelEntryId?: number | null
}

export interface ChatRequest extends ChatSettings {
  modelEntryId: number | null
  messages: ChatMessage[]
  embeddings?: number[][]
}

export interface ChatStoreState extends ChatSettings {
  models: ModelEntry[]
  selectedModelId: number | null
  chatStateSettings: {
    modelChatParams: ModelChatParams
    configuration: ChatStateConfiguration
  } | null
  chatList: ChatMessage[]
  currentUserName: string
  systemMessage: string
  requestPending: boolean
}

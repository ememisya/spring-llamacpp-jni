export type ChatMessageRole = 'user' | 'assistant' | 'system'

export interface ChatParamsLogIdentifierModel {
  id: number
  timestamp: string
}

export type ChatParamsLogIdentifierMap = Map<
  string,
  ChatParamsLogIdentifierModel[]
>

export interface ChatMessage {
  content: string
  role: ChatMessageRole
  id?: string | number
  emotion?: GoEmotionClassifier
  audio?: string | string[]
}

export interface GoEmotionClassifier {
  admiration: number
  amusement: number
  anger: number
  annoyance: number
  approval: number
  caring: number
  confusion: number
  curiosity: number
  desire: number
  disappointment: number
  disapproval: number
  disgust: number
  embarrassment: number
  excitement: number
  fear: number
  gratitude: number
  grief: number
  joy: number
  love: number
  nervousness: number
  optimism: number
  pride: number
  realization: number
  relief: number
  remorse: number
  sadness: number
  surprise: number
  neutral: number
}

export interface ChatParamsLog {
  chatParams: ChatParams
  id: number | string
  timestamp: number | string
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

export interface ApplicationConfig {
  featureSlots?: {
    bertEncoderSlot?: number | null
    t5EncoderSlot?: number | null
    ttsModelSlot?: number | null
  } | null
  ttsDescription?: string | null
  ttsSettings?: {
    contextLength?: number | null
    batchSize?: number | null
    uBatchSize?: number | null
    temperature?: number | null
    topK?: number | null
    maxTokens?: number | null
    minP?: number | null
    rngSeed?: number | null
  } | null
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

export interface ChatParams extends ChatSettings {
  id?: number
  messages: ChatMessage[]
  embeddings?: number[][]
}

export interface ChatState extends ChatSettings {
  applicationConfig: ApplicationConfig | null
  chatList: ChatMessage[]
  currentUserName: string
  systemMessage: string
  requestPending: number
}

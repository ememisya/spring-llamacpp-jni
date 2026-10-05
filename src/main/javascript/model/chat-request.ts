// Generated from Java during Maven process-classes.

import type { ChatMessage } from '@/domain/chat-message'
import type { ChatParams } from '@/domain/chat-params'
import type { SpeechModels } from './speech-models'

export interface ChatRequest {
  chatParams: ChatParams
  modelEntryId: number | null
  messages: ChatMessage[]
  embeddings?: number[][]
  speechModels?: SpeechModels | null
  truncateEncoderInput?: boolean
}

// Generated from Java during Maven process-classes.

import type { ChatParams } from '@/domain/chat-params'
import type { SpeechModels } from './speech-models'
import type { TtsParams } from '@/domain/tts-params'
import type { TtsStreamClip } from './tts-stream-clip'

export interface TtsStreamRequest {
  modelEntryId: number
  chatParams: ChatParams
  speechModels?: SpeechModels | null
  clips: TtsStreamClip[]
  embeddings: number[][][]
  ttsParams: TtsParams
}

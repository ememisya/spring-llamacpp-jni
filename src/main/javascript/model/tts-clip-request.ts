// Generated from Java during Maven process-classes.

import type { ChatRequest } from './chat-request'
import type { TtsParams } from '@/domain/tts-params'

export interface TtsClipRequest extends ChatRequest {
  ttsParams: TtsParams
}

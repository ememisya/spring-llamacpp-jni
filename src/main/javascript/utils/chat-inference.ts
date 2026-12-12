import axios from 'axios'
import * as api from '@/api/chat'
import type {
  ChatRequest,
  ClassifierRequest,
  SummaryRequest,
  TtsClipRequest,
  TtsStreamRequest,
} from '@/model'
import type { EncoderEmbeddings, GoEmotionClassifier } from '@/types'
import { GO_EMOTION_CATEGORIES } from '@/types/go-emotion'
import { extractEncoderEmbeddings } from './encoder'
import { isFiniteNumber, isRecord, isSafeInteger } from './json'
import { getTextResponse } from './request'

export interface ChatTurnStep {
  id: string
  serverId: string
  signal: AbortSignal
  index?: number
}

export interface EncoderContextLimit {
  promptTokens: number
  contextSize: number
  modelContextSize: number
}

export function getEncoderContextLimit(
  error: unknown,
): EncoderContextLimit | undefined {
  if (!axios.isAxiosError<unknown>(error) || error.response?.status !== 422)
    return undefined
  const data = error.response.data
  try {
    const limit: unknown = typeof data === 'string' ? JSON.parse(data) : data
    if (!isRecord(limit)) return undefined
    const { promptTokens, contextSize, modelContextSize } = limit
    if (
      isSafeInteger(promptTokens) &&
      isSafeInteger(contextSize) &&
      isSafeInteger(modelContextSize)
    ) {
      return { promptTokens, contextSize, modelContextSize }
    }
  } catch {
    // A response from an intermediary may not contain the encoder's JSON.
  }
  return undefined
}

export async function encodeChatInput(
  data: ChatRequest,
  turn: ChatTurnStep,
): Promise<EncoderEmbeddings> {
  const { id, index = 0, serverId, signal } = turn
  const response = await api.postEncoder(id, index, data, serverId, { signal })
  return extractEncoderEmbeddings(
    JSON.parse(getTextResponse(response, 'Encoder')),
  )
}

export async function classifyEmotion(
  data: ClassifierRequest,
  turn: ChatTurnStep,
): Promise<GoEmotionClassifier> {
  const { id, index = 0, serverId, signal } = turn
  const response = await api.postClassifier(id, index, data, serverId, {
    signal,
  })
  const payload: unknown = JSON.parse(getTextResponse(response, 'Classifier'))
  if (!isRecord(payload)) throw new Error('Classifier returned invalid scores.')
  const scores: GoEmotionClassifier = {}
  for (const category of GO_EMOTION_CATEGORIES) {
    if (!Object.hasOwn(payload, category)) continue
    const value = payload[category]
    if (!isFiniteNumber(value))
      throw new Error('Classifier returned invalid scores.')
    scores[category] = value
  }
  return scores
}

export async function synthesizeSpeechClip(
  data: TtsClipRequest,
  { id, index = 0, serverId, signal }: ChatTurnStep,
  admitted?: () => void,
): Promise<string> {
  if (admitted) {
    await api.admitTts(id, index, data, serverId, { signal })
    signal.throwIfAborted()
    admitted()
  }
  const response = admitted
    ? await api.getTts(id, index, serverId, { signal })
    : await api.postTts(id, index, data, serverId, { signal })
  return getTextResponse(response, 'Parler TTS')
}

export async function synthesizeSpeechStream(
  data: TtsStreamRequest,
  { id, serverId, signal }: ChatTurnStep,
): Promise<string> {
  const response = await api.postTtsStream(id, data, serverId, { signal })
  return getTextResponse(response, 'Parler TTS stream')
}

export async function completeChat(
  data: ChatRequest,
  { id, serverId, signal }: ChatTurnStep,
): Promise<string> {
  const response = await api.postCompletions(id, data, serverId, { signal })
  return getTextResponse(response, 'Completion')
}

export async function summarizeChat(
  data: SummaryRequest,
  { id, serverId, signal }: ChatTurnStep,
): Promise<string> {
  const response = await api.postSummary(id, data, serverId, { signal })
  return getTextResponse(response, 'Summary')
}

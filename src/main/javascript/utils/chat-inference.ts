import axios from 'axios'
import * as api from '@/api/chat'
import type {
  ChatRequest,
  ClassifierRequest,
  GeneratedImage,
  ImageProgress,
  ImageRequest,
  ScenePromptRequest,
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
  return getTextResponse(response, 'TTS')
}

export async function synthesizeSpeechStream(
  data: TtsStreamRequest,
  { id, serverId, signal }: ChatTurnStep,
): Promise<string> {
  const response = await api.postTtsStream(id, data, serverId, { signal })
  return getTextResponse(response, 'TTS stream')
}

export async function generateScenePrompt(
  data: ScenePromptRequest,
  { id, serverId, signal }: ChatTurnStep,
): Promise<string> {
  const response = await api.postScenePrompt(id, data, serverId, { signal })
  const prompt = getTextResponse(response, 'Scene prompt').trim()
  if (!prompt)
    throw new Error('The scene prompt model returned an empty prompt.')
  return prompt
}

const IMAGE_POLL_MS = 2000
const IMAGE_CHECK_TIMEOUT_MS = 5000
const IMAGE_STALL_MS = 60_000

export async function generateImage(
  data: ImageRequest,
  { id, serverId, signal: parent }: ChatTurnStep,
  onProgress?: (progress: ImageProgress, stalled: boolean) => void,
): Promise<GeneratedImage> {
  // Stop this pair of requests on disconnect without cancelling the resumable turn.
  const controller = new AbortController()
  const { signal } = controller
  const abort = () => controller.abort()
  parent.throwIfAborted()
  parent.addEventListener('abort', abort, { once: true })
  let timer: ReturnType<typeof setTimeout> | undefined
  let last: ImageProgress | undefined
  let changedAt = Date.now()
  const monitor = new Promise<never>((_, reject) => {
    async function check() {
      if (signal.aborted) return
      try {
        const update = await api.getImageProgress(id, serverId, {
          signal,
          timeout: IMAGE_CHECK_TIMEOUT_MS,
        })
        if (signal.aborted) return
        if (last?.stage !== update.stage || last.step !== update.step) {
          changedAt = Date.now()
          last = update
        }
        const stalled = Date.now() - changedAt >= IMAGE_STALL_MS
        // The server has the PNG but the original response was lost. Reattach by ID.
        if (stalled && update.stage === 'COMPLETE') {
          throw new axios.AxiosError('Image response timed out', 'ETIMEDOUT')
        }
        onProgress?.(update, stalled)
        timer = setTimeout(check, IMAGE_POLL_MS)
      } catch (error) {
        reject(error)
      }
    }
    timer = setTimeout(check, IMAGE_POLL_MS)
  })
  try {
    const image = api.postImage(id, data, serverId, { signal })
    const result = await Promise.race([image, monitor])
    if (!result?.imagePng?.startsWith('iVBORw0KGgo'))
      throw new Error('FLUX returned an invalid PNG.')
    if (!result.prompt?.trim())
      throw new Error('FLUX returned an empty prompt.')
    return result
  } finally {
    clearTimeout(timer)
    parent.removeEventListener('abort', abort)
    controller.abort()
  }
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

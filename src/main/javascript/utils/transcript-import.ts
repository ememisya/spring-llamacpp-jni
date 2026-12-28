import {
  canSummarize,
  type ChatMessage,
  type ChatMessageId,
  type ChatTranscript,
} from '@/types'
import type { ChatSummary } from './chat-summary'
import { isFiniteNumber, isRecord, isSafeInteger, isStringList } from './json'
import { createUuid } from './uuid'

function isScoreMap(value: unknown): boolean {
  return isRecord(value) && Object.values(value).every(isFiniteNumber)
}

function isMessageId(value: unknown): value is ChatMessageId {
  return typeof value === 'string' || isSafeInteger(value)
}

function isSummaryDetails(value: unknown): boolean {
  if (!isRecord(value)) return false
  const { modelId, model, batchPercent, contextPercent } = value
  return (
    isSafeInteger(modelId) &&
    modelId > 0 &&
    typeof model === 'string' &&
    !!model.trim() &&
    model.length <= 255 &&
    isSafeInteger(batchPercent) &&
    batchPercent >= 1 &&
    batchPercent <= 100 &&
    (contextPercent == null ||
      (isFiniteNumber(contextPercent) && contextPercent >= 0))
  )
}

export function isChatSummary(value: unknown): value is ChatSummary {
  return (
    isRecord(value) &&
    typeof value.id === 'string' &&
    !!value.id.trim() &&
    typeof value.content === 'string' &&
    !!value.content.trim() &&
    (value.details === undefined || isSummaryDetails(value.details)) &&
    Array.isArray(value.messageIds) &&
    value.messageIds.every(isMessageId)
  )
}

export function isChatMessage(value: unknown): value is ChatMessage {
  if (!isRecord(value)) return false
  const {
    id,
    role,
    content,
    audio,
    imagePng,
    imageReferences,
    imageDetails,
    emotion,
    sentenceEmotions,
  } = value
  return (
    typeof content === 'string' &&
    (role === 'assistant' || role === 'user' || role === 'system') &&
    (id === undefined || isMessageId(id)) &&
    (audio === undefined ||
      (isStringList(audio) &&
        audio.every((clip) => clip.startsWith('data:audio/')))) &&
    (imagePng === undefined || typeof imagePng === 'string') &&
    (imageReferences === undefined || isStringList(imageReferences)) &&
    (imageDetails === undefined ||
      (isRecord(imageDetails) &&
        typeof imageDetails.prompt === 'string' &&
        (imageDetails.originalPrompt == null ||
          typeof imageDetails.originalPrompt === 'string') &&
        (imageDetails.negativePrompt == null ||
          typeof imageDetails.negativePrompt === 'string'))) &&
    (emotion === undefined || isScoreMap(emotion)) &&
    (sentenceEmotions === undefined ||
      (Array.isArray(sentenceEmotions) &&
        sentenceEmotions.every(
          (entry: unknown) =>
            isRecord(entry) &&
            isSafeInteger(entry.start) &&
            isSafeInteger(entry.end) &&
            isScoreMap(entry.scores),
        )))
  )
}

export async function readTranscript(file: File): Promise<ChatTranscript> {
  if (!file.name.toLowerCase().endsWith('.json'))
    throw new TypeError('Expected a JSON file')
  const data: unknown = JSON.parse(await file.text())
  // Earlier exports contained only the message array.
  const transcript = Array.isArray(data) ? { messages: data } : data
  if (!isRecord(transcript)) throw new TypeError('Invalid chat transcript')
  const { messages, summaries = [] } = transcript
  if (
    !Array.isArray(messages) ||
    !messages.every(isChatMessage) ||
    !Array.isArray(summaries) ||
    !summaries.every(isChatSummary) ||
    (!messages.length && !summaries.length)
  )
    throw new TypeError('Invalid chat transcript')

  // Edits and cached media both use the message ID as their key.
  const ids = new Set<ChatMessageId>()
  const unassigned = new Set<ChatMessageId>()
  for (const message of messages) {
    message.id ??= createUuid()
    if (ids.has(message.id)) throw new TypeError('Duplicate message ID')
    ids.add(message.id)
    if (canSummarize(message)) unassigned.add(message.id)
  }
  const summaryIds = new Set<string>()
  for (const summary of summaries) {
    if (summaryIds.has(summary.id)) throw new TypeError('Duplicate summary ID')
    summaryIds.add(summary.id)
    for (const id of summary.messageIds) {
      if (!unassigned.delete(id)) throw new TypeError('Invalid summary link')
    }
  }
  return { messages, summaries }
}

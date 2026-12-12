import type { ChatFlowRules, ChatMessageId } from '@/types'
import type {
  ChatParams,
  FeatureSlots,
  SummaryParams,
  TtsParams,
} from '@/domain'
import type {
  ChatRequest,
  SummaryRequest,
  TtsDescriptionRuleSettings,
} from '@/model'
import { isRecord, isSafeInteger } from './json'
import { createUuid } from './uuid'

const storageKey = 'spring-llamacpp-jni-chat-turn'
const expandedTurnKey = `${storageKey}-expanded-preview`

export interface ChatTurnFeatures {
  slots: FeatureSlots | null
  rules: ChatFlowRules
  ttsDescriptionRules: TtsDescriptionRuleSettings[]
  registeredBertId: number | null
  warnings: string[]
  profiles: Partial<Record<number, ChatParams | string>>
  summaryParams: SummaryParams
  ttsParams: TtsParams
}

type ChatTurnStage =
  | 'preparingReply'
  | 'summarizingChat'
  | 'generatingReply'
  | 'analyzingEmotion'
  | 'encodingSpeech'
  | 'generatingSpeech'
  | 'switchingChatModel'
  | 'finishingReply'

export interface ChatTurnProgress {
  stage: ChatTurnStage
  text?: string
  trackStreamClips?: boolean
  speechClips?: {
    sourceEnd: number
    complete: boolean
    continuesSentence?: boolean
  }[]
}

export interface ChatTurn {
  id: string
  serverId: string
  modelId: number
  text: string
  prompt?: ChatRequest['messages']
  request?: ChatRequest
  compaction?: {
    request: SummaryRequest
    messageIds: ChatMessageId[]
    replacedSummaryIds?: string[]
  }
  features?: ChatTurnFeatures
  encoderChoices?: Record<number, 'truncate' | 'skip'>
}

export function createChatTurn(
  serverId: string,
  modelId: number,
  text: string,
): ChatTurn {
  return { id: createUuid(), serverId, modelId, text }
}

export function readChatTurn(): ChatTurn | null {
  try {
    const saved = sessionStorage.getItem(storageKey)
    const data: unknown = saved ? JSON.parse(saved) : null
    if (!isRecord(data)) return null
    const { id, serverId, modelId, text } = data
    if (
      typeof id !== 'string' ||
      typeof serverId !== 'string' ||
      !isSafeInteger(modelId) ||
      typeof text !== 'string'
    )
      return null
    // Only this client writes the optional inference snapshots in sessionStorage.
    return { ...data, id, serverId, modelId, text }
  } catch {
    return null
  }
}

export function saveChatTurn(turn: ChatTurn | null) {
  try {
    if (turn) sessionStorage.setItem(storageKey, JSON.stringify(turn))
    else {
      sessionStorage.removeItem(storageKey)
      sessionStorage.removeItem(expandedTurnKey)
    }
  } catch (error) {
    console.debug('Could not update the pending chat turn', error)
  }
}

export function readExpandedChatTurn(): string | null {
  try {
    return sessionStorage.getItem(expandedTurnKey)
  } catch {
    return null
  }
}

export function saveExpandedChatTurn(turnId: string | null) {
  try {
    if (turnId) sessionStorage.setItem(expandedTurnKey, turnId)
    else sessionStorage.removeItem(expandedTurnKey)
  } catch (error) {
    console.debug('Could not update the chat turn preview', error)
  }
}

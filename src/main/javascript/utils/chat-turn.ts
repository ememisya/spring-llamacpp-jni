import type { ChatFlowRules } from '@/types'
import type { ChatParams, FeatureSlots } from '@/domain'
import type { ChatRequest, TtsDescriptionRuleSettings } from '@/model'
import { isRecord, isSafeInteger } from './json'

const storageKey = 'spring-llamacpp-jni-chat-turn'
const expandedTurnKey = `${storageKey}-expanded-preview`

export interface ChatTurnFeatures {
  slots: FeatureSlots | null
  rules: ChatFlowRules
  ttsDescriptionRules: TtsDescriptionRuleSettings[]
  registeredBertId: number | null
  warnings: string[]
  profiles: Partial<Record<number, ChatParams | string>>
}

type ChatTurnStage =
  | 'preparingReply'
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
  features?: ChatTurnFeatures
  encoderChoices?: Record<number, 'truncate' | 'skip'>
}

export function createChatTurn(
  serverId: string,
  modelId: number,
  text: string,
): ChatTurn {
  // getRandomValues also works when a local server is accessed over plain HTTP on the LAN.
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const view = new DataView(bytes.buffer)
  view.setUint8(6, (view.getUint8(6) & 0x0f) | 0x40)
  view.setUint8(8, (view.getUint8(8) & 0x3f) | 0x80)
  const hex = Array.from(bytes, (byte) =>
    byte.toString(16).padStart(2, '0'),
  ).join('')
  const id = `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
  return { id, serverId, modelId, text }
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

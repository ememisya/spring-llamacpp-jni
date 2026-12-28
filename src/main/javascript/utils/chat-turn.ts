import type { ChatFlowRules, ChatMessageId } from '@/types'
import type {
  ChatParams,
  FeatureSlots,
  ImageDetails,
  ModelEntry,
  SummaryDetails,
  SummaryParams,
  TtsParams,
} from '@/domain'
import type {
  ImageProgress,
  ImageRequest,
  ScenePromptRequest,
  ChatRequest,
  SummaryRequest,
  TtsDescriptionRuleSettings,
} from '@/model'
import { isRecord, isSafeInteger } from './json'
import { createUuid } from './uuid'
import type { SpeechEngine } from './speech'

import { workspaceKey } from './workspace'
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
  speechPurpose?: SpeechEngine['purpose']
  ttsParams: TtsParams
}

type ChatTurnStage =
  | 'preparingReply'
  | 'summarizingChat'
  | 'generatingReply'
  | 'writingScenePrompt'
  | 'generatingImage'
  | 'analyzingEmotion'
  | 'encodingSpeech'
  | 'generatingSpeech'
  | 'switchingChatModel'
  | 'finishingReply'

export interface ChatTurnProgress {
  stage: ChatTurnStage
  image?: ImageProgress
  stalled?: boolean
  text?: string
  trackStreamClips?: boolean
  speechClips?: {
    sourceEnd: number
    complete: boolean
    continuesSentence?: boolean
  }[]
}

export interface ImageTurn {
  id: string
  serverId: string
  image: true
  scene?: ScenePromptRequest
  references?: string[]
  settings?: Omit<ImageDetails, 'prompt'>
  text: string
}

export type PendingTurn = ChatTurn | ImageTurn

export interface ChatTurn {
  image?: false
  id: string
  serverId: string
  modelId: number
  text: string
  prompt?: ChatRequest['messages']
  request?: ChatRequest
  compaction?: {
    request: SummaryRequest
    details?: SummaryDetails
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

export function createImageTurn(
  serverId: string,
  request: ImageRequest | ScenePromptRequest,
  model?: ModelEntry,
): ImageTurn {
  const { references, negativePrompt, imageToImage } =
    'prompt' in request ? request : {}
  return {
    id: createUuid(),
    serverId,
    image: true,
    ...('prompt' in request
      ? { text: request.prompt }
      : { text: '', scene: request }),
    settings: {
      ...(negativePrompt && { negativePrompt }),
      ...(imageToImage != null && { imageToImage }),
      ...(model && {
        modelId: model.id,
        model: model.label,
        purpose: model.purpose,
        ...(model.fluxParams && { params: { ...model.fluxParams } }),
      }),
    },
    ...(references && { references }),
  }
}

export function readChatTurn(): PendingTurn | null {
  try {
    const saved = sessionStorage.getItem(workspaceKey(storageKey))
    const data: unknown = saved ? JSON.parse(saved) : null
    if (!isRecord(data)) return null
    const { id, serverId, modelId, text } = data
    if (
      typeof id !== 'string' ||
      typeof serverId !== 'string' ||
      typeof text !== 'string'
    )
      return null
    if (data.image === true) {
      const references = data.references
      if (
        references !== undefined &&
        (!Array.isArray(references) ||
          references.length > 10 ||
          !references.every((item) => typeof item === 'string'))
      )
        return null
      return {
        ...data,
        id,
        serverId,
        image: true,
        text,
        ...(references && { references }),
      }
    }
    if (!isSafeInteger(modelId) || data.image) return null
    // Only this client writes the optional inference snapshots in sessionStorage.
    return { ...data, id, serverId, modelId, text }
  } catch {
    return null
  }
}

export function saveChatTurn(turn: PendingTurn | null) {
  try {
    if (turn)
      sessionStorage.setItem(workspaceKey(storageKey), JSON.stringify(turn))
    else {
      sessionStorage.removeItem(workspaceKey(storageKey))
      sessionStorage.removeItem(workspaceKey(expandedTurnKey))
    }
  } catch (error) {
    console.debug('Could not update the pending chat turn', error)
  }
}

export function readExpandedChatTurn(): string | null {
  try {
    return sessionStorage.getItem(workspaceKey(expandedTurnKey))
  } catch {
    return null
  }
}

export function saveExpandedChatTurn(turnId: string | null) {
  try {
    if (turnId) sessionStorage.setItem(workspaceKey(expandedTurnKey), turnId)
    else sessionStorage.removeItem(workspaceKey(expandedTurnKey))
  } catch (error) {
    console.debug('Could not update the chat turn preview', error)
  }
}

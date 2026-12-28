// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { ChatRequest } from '@/model/chat-request'
import type { ChatTurnPreview } from '@/model/chat-turn-preview'
import type { ClassifierRequest } from '@/model/classifier-request'
import type { GeneratedImage } from '@/model/generated-image'
import type { ImageProgress } from '@/model/image-progress'
import type { ImageRequest } from '@/model/image-request'
import type { ScenePromptRequest } from '@/model/scene-prompt-request'
import type { SummaryRequest } from '@/model/summary-request'
import type { TtsClipRequest } from '@/model/tts-clip-request'
import type { TtsStreamRequest } from '@/model/tts-stream-request'

/**
 * HTTP POST /v1/chat/token-count
 * Java method: com.ememisya.llamacpp.controller.ChatController.postTokenCount
 */
export function postTokenCount(
  requestBody: ChatRequest,
  options?: RequestOptions,
): Promise<number> {
  return sendRequest<number>(
    { method: 'POST', url: '/v1/chat/token-count', data: requestBody },
    options,
  )
}

/**
 * HTTP DELETE /v1/chat/turns/{id}
 * Java method: com.ememisya.llamacpp.controller.ChatController.deleteTurn
 */
export function deleteTurn(
  id: string,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    { method: 'DELETE', url: `/v1/chat/turns/${encodeURIComponent(id)}` },
    options,
  )
}

/**
 * HTTP DELETE /v1/chat/turns/{id}/generation
 * Java method: com.ememisya.llamacpp.controller.ChatController.cancelTurn
 */
export function cancelTurn(
  id: string,
  serverId: string,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    {
      method: 'DELETE',
      url: `/v1/chat/turns/${encodeURIComponent(id)}/generation`,
      headers: { 'X-Chat-Server': serverId },
    },
    options,
  )
}

/**
 * HTTP GET /v1/chat/turns/{id}/preview
 * Java method: com.ememisya.llamacpp.controller.ChatController.getTurnPreview
 */
export function getTurnPreview(
  id: string,
  options?: RequestOptions,
): Promise<ChatTurnPreview> {
  return sendRequest<ChatTurnPreview>(
    { method: 'GET', url: `/v1/chat/turns/${encodeURIComponent(id)}/preview` },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/classifiers/{step}
 * Java method: com.ememisya.llamacpp.controller.ChatController.postClassifier
 */
export function postClassifier(
  turnId: string,
  step: number,
  requestBody: ClassifierRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/classifiers/${encodeURIComponent(step)}`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/completion
 * Java method: com.ememisya.llamacpp.controller.ChatController.postCompletions
 */
export function postCompletions(
  turnId: string,
  requestBody: ChatRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/completion`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/encoders/{step}
 * Java method: com.ememisya.llamacpp.controller.ChatController.postEncoder
 */
export function postEncoder(
  turnId: string,
  step: number,
  requestBody: ChatRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/encoders/${encodeURIComponent(step)}`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/image
 * Java method: com.ememisya.llamacpp.controller.ChatController.postImage
 */
export function postImage(
  turnId: string,
  requestBody: ImageRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<GeneratedImage> {
  return sendRequest<GeneratedImage>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/image`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
    },
    options,
  )
}

/**
 * HTTP GET /v1/chat/turns/{turnId}/image/progress
 * Java method: com.ememisya.llamacpp.controller.ChatController.getImageProgress
 */
export function getImageProgress(
  turnId: string,
  serverId: string,
  options?: RequestOptions,
): Promise<ImageProgress> {
  return sendRequest<ImageProgress>(
    {
      method: 'GET',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/image/progress`,
      headers: { 'X-Chat-Server': serverId },
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/scene-prompt
 * Java method: com.ememisya.llamacpp.controller.ChatController.postScenePrompt
 */
export function postScenePrompt(
  turnId: string,
  requestBody: ScenePromptRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/scene-prompt`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP GET /v1/chat/turns/{turnId}/speech-clips/{step}
 * Java method: com.ememisya.llamacpp.controller.ChatController.getTts
 */
export function getTts(
  turnId: string,
  step: number,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'GET',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/speech-clips/${encodeURIComponent(step)}`,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/speech-clips/{step}
 * Java method: com.ememisya.llamacpp.controller.ChatController.postTts
 */
export function postTts(
  turnId: string,
  step: number,
  requestBody: TtsClipRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/speech-clips/${encodeURIComponent(step)}`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/speech-clips/{step}/admission
 * Java method: com.ememisya.llamacpp.controller.ChatController.admitTts
 */
export function admitTts(
  turnId: string,
  step: number,
  requestBody: TtsClipRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/speech-clips/${encodeURIComponent(step)}/admission`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/speech-stream
 * Java method: com.ememisya.llamacpp.controller.ChatController.postTtsStream
 */
export function postTtsStream(
  turnId: string,
  requestBody: TtsStreamRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/speech-stream`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat/turns/{turnId}/summary
 * Java method: com.ememisya.llamacpp.controller.ChatController.postSummary
 */
export function postSummary(
  turnId: string,
  requestBody: SummaryRequest,
  serverId: string,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'POST',
      url: `/v1/chat/turns/${encodeURIComponent(turnId)}/summary`,
      data: requestBody,
      headers: { 'X-Chat-Server': serverId },
      responseType: 'text',
    },
    options,
  )
}

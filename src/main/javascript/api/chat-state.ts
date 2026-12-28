// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { ChatStateIdentifier } from '@/model/chat-state-identifier'
import type { ChatStateName } from '@/model/chat-state-name'
import type { ChatStateView } from '@/model/chat-state-view'
import type { SaveChatStateRequest } from '@/model/save-chat-state-request'

/**
 * HTTP GET /v1/chat-states
 * Java method: com.ememisya.llamacpp.controller.ChatStateController.getChatStateIdentifiers
 */
export function getChatStateIdentifiers(
  queryParams?: { year?: number },
  options?: RequestOptions,
): Promise<ChatStateIdentifier[]> {
  return sendRequest<ChatStateIdentifier[]>(
    { method: 'GET', url: '/v1/chat-states', params: queryParams },
    options,
  )
}

/**
 * HTTP POST /v1/chat-states
 * Java method: com.ememisya.llamacpp.controller.ChatStateController.postChatState
 */
export function postChatState(
  request: SaveChatStateRequest,
  options?: RequestOptions,
): Promise<ChatStateView> {
  return sendRequest<ChatStateView>(
    { method: 'POST', url: '/v1/chat-states', data: request },
    options,
  )
}

/**
 * HTTP DELETE /v1/chat-states/{id}
 * Java method: com.ememisya.llamacpp.controller.ChatStateController.deleteChatState
 */
export function deleteChatState(
  id: number,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    { method: 'DELETE', url: `/v1/chat-states/${encodeURIComponent(id)}` },
    options,
  )
}

/**
 * HTTP PUT /v1/chat-states/{id}/name
 * Java method: com.ememisya.llamacpp.controller.ChatStateController.putStateName
 */
export function putStateName(
  id: number,
  request: ChatStateName,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    {
      method: 'PUT',
      url: `/v1/chat-states/${encodeURIComponent(id)}/name`,
      data: request,
    },
    options,
  )
}

/**
 * HTTP POST /v1/chat-states/{id}/restore
 * Java method: com.ememisya.llamacpp.controller.ChatStateController.postRestore
 */
export function postRestore(
  id: number,
  options?: RequestOptions,
): Promise<ChatStateView> {
  return sendRequest<ChatStateView>(
    {
      method: 'POST',
      url: `/v1/chat-states/${encodeURIComponent(id)}/restore`,
    },
    options,
  )
}

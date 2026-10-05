// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { ChatParams } from '@/domain/chat-params'
import type { ModelEntry } from '@/domain/model-entry'
import type { ModelEntryRequest } from '@/model/model-entry-request'
import type { ModelSelection } from '@/model/model-selection'
import type { OrderedRules } from '@/model/ordered-rules'
import type { PatchOperation } from '@/model/patch-operation'
import type { TtsDescriptionRuleSettings } from '@/model/tts-description-rule-settings'

/**
 * HTTP GET /v1/model-entries
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.getModelEntries
 */
export function getModelEntries(
  options?: RequestOptions,
): Promise<ModelEntry[]> {
  return sendRequest<ModelEntry[]>(
    { method: 'GET', url: '/v1/model-entries' },
    options,
  )
}

/**
 * HTTP POST /v1/model-entries
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.postModelEntry
 */
export function postModelEntry(
  request: ModelEntryRequest,
  options?: RequestOptions,
): Promise<ModelEntry> {
  return sendRequest<ModelEntry>(
    { method: 'POST', url: '/v1/model-entries', data: request },
    options,
  )
}

/**
 * HTTP GET /v1/model-entries/selection
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.getSelection
 */
export function getSelection(
  options?: RequestOptions,
): Promise<ModelSelection> {
  return sendRequest<ModelSelection>(
    { method: 'GET', url: '/v1/model-entries/selection' },
    options,
  )
}

/**
 * HTTP DELETE /v1/model-entries/{id}
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.deleteModelEntry
 */
export function deleteModelEntry(
  id: number,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    { method: 'DELETE', url: `/v1/model-entries/${encodeURIComponent(id)}` },
    options,
  )
}

/**
 * HTTP PATCH /v1/model-entries/{id}
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.patchModelEntry
 */
export function patchModelEntry(
  id: number,
  patch: PatchOperation[],
  options?: RequestOptions,
): Promise<ModelEntry> {
  return sendRequest<ModelEntry>(
    {
      method: 'PATCH',
      url: `/v1/model-entries/${encodeURIComponent(id)}`,
      data: patch,
      headers: { 'Content-Type': 'application/json-patch+json' },
    },
    options,
  )
}

/**
 * HTTP GET /v1/model-entries/{id}/chat-params
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.getChatParams
 */
export function getChatParams(
  id: number,
  options?: RequestOptions,
): Promise<ChatParams> {
  return sendRequest<ChatParams>(
    {
      method: 'GET',
      url: `/v1/model-entries/${encodeURIComponent(id)}/chat-params`,
    },
    options,
  )
}

/**
 * HTTP PATCH /v1/model-entries/{id}/chat-params
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.patchChatParams
 */
export function patchChatParams(
  id: number,
  patch: PatchOperation[],
  options?: RequestOptions,
): Promise<ChatParams> {
  return sendRequest<ChatParams>(
    {
      method: 'PATCH',
      url: `/v1/model-entries/${encodeURIComponent(id)}/chat-params`,
      data: patch,
      headers: { 'Content-Type': 'application/json-patch+json' },
    },
    options,
  )
}

/**
 * HTTP POST /v1/model-entries/{id}/load
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.postLoad
 */
export function postLoad(id: number, options?: RequestOptions): Promise<void> {
  return sendRequest<void>(
    { method: 'POST', url: `/v1/model-entries/${encodeURIComponent(id)}/load` },
    options,
  )
}

/**
 * HTTP GET /v1/model-entries/{id}/tts-description-rules
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.getTtsDescriptionRules
 */
export function getTtsDescriptionRules(
  id: number,
  options?: RequestOptions,
): Promise<OrderedRules<TtsDescriptionRuleSettings>> {
  return sendRequest<OrderedRules<TtsDescriptionRuleSettings>>(
    {
      method: 'GET',
      url: `/v1/model-entries/${encodeURIComponent(id)}/tts-description-rules`,
    },
    options,
  )
}

/**
 * HTTP PATCH /v1/model-entries/{id}/tts-description-rules
 * Java method: com.ememisya.llamacpp.controller.ModelEntryController.patchTtsDescriptionRules
 */
export function patchTtsDescriptionRules(
  id: number,
  patch: PatchOperation[],
  options?: RequestOptions,
): Promise<OrderedRules<TtsDescriptionRuleSettings>> {
  return sendRequest<OrderedRules<TtsDescriptionRuleSettings>>(
    {
      method: 'PATCH',
      url: `/v1/model-entries/${encodeURIComponent(id)}/tts-description-rules`,
      data: patch,
      headers: { 'Content-Type': 'application/json-patch+json' },
    },
    options,
  )
}

// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { ChatFlowRuleSettings } from '@/model/chat-flow-rule-settings'
import type { OrderedRules } from '@/model/ordered-rules'
import type { PatchOperation } from '@/model/patch-operation'

/**
 * HTTP GET /v1/chat-flow
 * Java method: com.ememisya.llamacpp.controller.ChatFlowController.getChatFlow
 */
export function getChatFlow(
  options?: RequestOptions,
): Promise<OrderedRules<ChatFlowRuleSettings>> {
  return sendRequest<OrderedRules<ChatFlowRuleSettings>>(
    { method: 'GET', url: '/v1/chat-flow' },
    options,
  )
}

/**
 * HTTP PATCH /v1/chat-flow
 * Java method: com.ememisya.llamacpp.controller.ChatFlowController.patchChatFlow
 */
export function patchChatFlow(
  patch: PatchOperation[],
  options?: RequestOptions,
): Promise<OrderedRules<ChatFlowRuleSettings>> {
  return sendRequest<OrderedRules<ChatFlowRuleSettings>>(
    {
      method: 'PATCH',
      url: '/v1/chat-flow',
      data: patch,
      headers: { 'Content-Type': 'application/json-patch+json' },
    },
    options,
  )
}

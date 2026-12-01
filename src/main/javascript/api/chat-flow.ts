import type { ChatFlow } from '@/types'
import request, { getResponseBody } from '@/utils/request'

const chatFlowUrl = '/chat-flow'

export function getChatFlow(): Promise<ChatFlow> {
  return request.get(chatFlowUrl).then(getResponseBody<ChatFlow>)
}

export function putChatFlow(rules: ChatFlow): Promise<ChatFlow> {
  return request.put(chatFlowUrl, rules).then(getResponseBody<ChatFlow>)
}

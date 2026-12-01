import type {
  ChatState,
  ChatStateIdentifier,
  SaveChatStateRequest,
} from '@/types'
import request, { getResponseBody } from '@/utils/request'

const chatStatesUrl = '/chat-states'

export function postChatState(data: SaveChatStateRequest): Promise<ChatState> {
  return request.post(chatStatesUrl, data).then(getResponseBody<ChatState>)
}

export function getChatState(id: number): Promise<ChatState> {
  return request.get(`${chatStatesUrl}/${id}`).then(getResponseBody<ChatState>)
}

export function postRestore(id: number): Promise<ChatState> {
  return request
    .post(`${chatStatesUrl}/${id}/restore`)
    .then(getResponseBody<ChatState>)
}

export async function deleteChatState(id: number): Promise<void> {
  await request.delete(`${chatStatesUrl}/${id}`)
}

export function getChatStateIdentifiers(
  year: number,
): Promise<ChatStateIdentifier[]> {
  return request
    .get(`${chatStatesUrl}/identifiers`, { params: { year } })
    .then(getResponseBody<ChatStateIdentifier[]>)
}

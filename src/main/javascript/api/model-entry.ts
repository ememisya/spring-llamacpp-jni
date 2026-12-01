import type {
  ChatParams,
  ModelEntry,
  ModelEntryRequest,
  FeatureSlots,
} from '@/types'
import request, { getResponseBody } from '@/utils/request'

const catalogUrl = '/model-entries'

export function getModelEntries(): Promise<ModelEntry[]> {
  return request.get(catalogUrl).then(getResponseBody<ModelEntry[]>)
}

export function getSelection(): Promise<{ modelEntryId: number | null }> {
  return request
    .get(catalogUrl + '/selection')
    .then(getResponseBody<{ modelEntryId: number | null }>)
}

export function postModelEntry(
  settings: ModelEntryRequest,
): Promise<ModelEntry> {
  return request.post(catalogUrl, settings).then(getResponseBody<ModelEntry>)
}

export function putModelEntry(
  id: number,
  settings: ModelEntryRequest,
): Promise<ModelEntry> {
  return request
    .put(`${catalogUrl}/${id}`, settings)
    .then(getResponseBody<ModelEntry>)
}

export async function deleteModelEntry(id: number): Promise<void> {
  await request.delete(`${catalogUrl}/${id}`)
}

export async function postLoad(id: number): Promise<void> {
  await request.post(`${catalogUrl}/${id}/load`)
}

export function getFeatureSlots(): Promise<FeatureSlots> {
  return request
    .get(`${catalogUrl}/feature-slots`)
    .then(getResponseBody<FeatureSlots>)
}

export function putFeatureSlots(slots: FeatureSlots): Promise<FeatureSlots> {
  return request
    .put(`${catalogUrl}/feature-slots`, slots)
    .then(getResponseBody<FeatureSlots>)
}

export function getChatParams(id: number): Promise<ChatParams> {
  return request
    .get(`${catalogUrl}/${id}/chat-params`)
    .then(getResponseBody<ChatParams>)
}

export function putChatParams(
  id: number,
  settings: ChatParams,
): Promise<ChatParams> {
  return request
    .put(`${catalogUrl}/${id}/chat-params`, settings)
    .then(getResponseBody<ChatParams>)
}

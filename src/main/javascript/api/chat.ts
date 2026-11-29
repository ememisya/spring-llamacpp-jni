import request, { getResponseBody, getTextResponse } from '@/utils/request'
import type {
  ChatParams,
  ApiResponse,
  ChatParamsLog,
  ChatParamsLogIdentifierModel,
  ApplicationConfig,
  ClassifierRequest,
  EncoderResponse,
  GoEmotionClassifier,
} from '@/types'

export interface EncoderOptions {
  applyTemplate?: boolean
  withEmbeddings?: boolean
  decode?: boolean
}

export function postEncoder(
  data: ChatParams,
  options: EncoderOptions = {},
): Promise<EncoderResponse> {
  return request({
    url: '/chat/encoder',
    method: 'post',
    responseType: 'text',
    params: options,
    data,
  }).then((response) => {
    return JSON.parse(getTextResponse(response, 'Encoder')) as EncoderResponse
  })
}

export function postClassifier(
  data: ClassifierRequest,
  type = 'bert-go-emotion',
): Promise<GoEmotionClassifier> {
  return request({
    url: '/chat/classifier',
    method: 'post',
    responseType: 'text',
    params: { type },
    data,
  }).then((response) => {
    return JSON.parse(
      getTextResponse(response, 'Classifier'),
    ) as GoEmotionClassifier
  })
}

export function postTts(data: ChatParams): Promise<string> {
  return request({
    url: '/chat/tts',
    method: 'post',
    responseType: 'text',
    data,
  }).then((response) => {
    return getTextResponse(response, 'Parler TTS')
  })
}

export function postCompletions(
  data: ChatParams,
  forceNewContext?: boolean,
): Promise<string> {
  if (forceNewContext) {
    return request({
      url: '/chat/completions',
      method: 'post',
      responseType: 'text',
      params: { forceNewContext: true },
      data,
    }).then((response) => getTextResponse(response, 'Completion'))
  }
  return request({
    url: '/chat/completions',
    method: 'post',
    responseType: 'text',
    data,
  }).then((response) => getTextResponse(response, 'Completion'))
}

export function postTokenCount(data: ChatParams): Promise<ApiResponse<number>> {
  return request({
    url: '/chat/token-count',
    method: 'post',
    data,
  })
}

export function postChatParamsLog(
  data: ChatParams,
): Promise<ApiResponse<ChatParamsLog>> {
  return request({
    url: '/chat/chat-params-log',
    method: 'post',
    data,
  })
}

export function getModelsList(): Promise<string[]> {
  return request({
    url: '/chat/models-list',
    method: 'get',
  }).then((response) => getResponseBody<string[]>(response))
}

export function getModelSlot(): Promise<number> {
  return request({
    url: '/chat/model-slot',
    method: 'get',
  }).then((response) => getResponseBody<number>(response))
}

export function getApplicationConfig(): Promise<ApplicationConfig> {
  return request({
    url: '/chat/application-config',
    method: 'get',
  }).then((response) => getResponseBody<ApplicationConfig>(response))
}

export function postReloadModel(
  modelIndex: number,
): Promise<ApiResponse<void>> {
  return request({
    url: '/chat/reload-model',
    method: 'post',
    params: { modelIndex },
  })
}

export function getChatParamsLog(
  id: number,
): Promise<ApiResponse<ChatParamsLog>> {
  return request({
    url: '/chat/chat-params-log',
    method: 'get',
    params: { id },
  })
}

export function deleteChatParamsLog(id: number): Promise<ApiResponse<void>> {
  return request({
    url: '/chat/chat-params-log',
    method: 'delete',
    params: { id },
  })
}

export function getChatParamsLogIdentifiers(
  year: number,
): Promise<ApiResponse<ChatParamsLogIdentifierModel[]>> {
  return request({
    url: '/chat/chat-params-log-identifiers',
    method: 'get',
    params: { year },
  })
}

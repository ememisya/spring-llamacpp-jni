import request, { getResponseBody, getTextResponse } from '@/utils/request'
import type {
  ChatRequest,
  ChatStateIdentifier,
  ClassifierRequest,
  EncoderResponse,
  GoEmotionClassifier,
} from '@/types'

export interface EncoderOptions {
  applyTemplate?: boolean
  withEmbeddings?: boolean
  decode?: boolean
}

/** Response from the latest-state endpoint, with the transcript inside its parameters. */
export interface LegacyChatState extends ChatStateIdentifier {
  chatParams: ChatRequest & { id?: number | null; systemMessage?: string }
}

export function getLast(time?: string): Promise<LegacyChatState> {
  return request({
    url: '/chat/last',
    method: 'get',
    params: { time },
  }).then(getResponseBody<LegacyChatState>)
}

export function postEncoder(
  data: ChatRequest,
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

export function postTts(data: ChatRequest): Promise<string> {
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
  data: ChatRequest,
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

export function postTokenCount(data: ChatRequest): Promise<number> {
  return request({
    url: '/chat/token-count',
    method: 'post',
    data,
  }).then(getResponseBody<number>)
}

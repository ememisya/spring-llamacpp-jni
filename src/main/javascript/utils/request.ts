import axios, { type AxiosInstance } from 'axios'
import i18n from '@/plugins/i18n'
import { showSnackbar } from '@/composables/useSnackbar'
import { isRecord, isSafeInteger } from './json'

/** Identifies connection failures and HTTP responses from an unavailable upstream. */
export function isBackendUnavailable(error: unknown): boolean {
  if (!axios.isAxiosError(error) || axios.isCancel(error)) return false
  if (error.response) return [502, 503, 504].includes(error.response.status)
  return error.code !== 'ECONNABORTED' && error.code !== 'ETIMEDOUT'
}

/** A client-side timeout can leave an already submitted turn running on the server. */
export function isRequestTimeout(error: unknown): boolean {
  return (
    axios.isAxiosError(error) &&
    !error.response &&
    (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT')
  )
}

/** Identifies a turn whose application instance has been replaced. */
export function isChatTurnInterrupted(error: unknown): boolean {
  return axios.isAxiosError(error) && error.response?.status === 410
}

interface ModelMemoryFailure {
  stage: 'WEIGHTS' | 'CONTEXT'
  modelLabel: string
  concurrentSpeechContexts?: number
}

/** Reads the allocation phase and retry details supplied by the backend. */
export function getModelMemoryFailure(
  error: unknown,
): ModelMemoryFailure | undefined {
  if (!axios.isAxiosError<unknown>(error) || error.response?.status !== 500)
    return undefined
  const data = error.response.data
  try {
    const body: unknown = typeof data === 'string' ? JSON.parse(data) : data
    if (
      isRecord(body) &&
      body.code === 'MODEL_OUT_OF_MEMORY' &&
      typeof body.message === 'string' &&
      typeof body.modelLabel === 'string' &&
      (body.stage === 'WEIGHTS' || body.stage === 'CONTEXT')
    ) {
      const { stage, modelLabel, concurrentSpeechContexts } = body
      return {
        stage,
        modelLabel,
        ...(isSafeInteger(concurrentSpeechContexts) && {
          concurrentSpeechContexts,
        }),
      }
    }
  } catch {
    // Other 500 responses may have plain-text error bodies.
  }
  return undefined
}

/** Identifies a speech request that could not acquire a context. */
export function isSpeechCapacityError(error: unknown): boolean {
  if (!axios.isAxiosError<unknown>(error) || error.response?.status !== 429)
    return false
  const data = error.response.data
  try {
    const body: unknown = typeof data === 'string' ? JSON.parse(data) : data
    return isRecord(body) && body.code === 'SPEECH_CAPACITY_REACHED'
  } catch {
    return false
  }
}

/** Identifies allocation failures that already carry model-specific guidance. */
export function isModelMemoryFailure(error: unknown): boolean {
  return getModelMemoryFailure(error) !== undefined
}

/** Checks an HTTP response body from a native endpoint that returns text. */
export function getTextResponse(body: unknown, operation: string): string {
  if (typeof body !== 'string') {
    throw new Error(`${operation} returned an unexpected response.`)
  }
  return body
}

/** Returns backend error details when available, with a stable fallback. */
export function getRequestErrorMessage(
  error: unknown,
  fallback: string,
): string {
  if (!error || typeof error !== 'object') return fallback

  if ('response' in error) {
    const response = (error as { response?: unknown }).response
    if (response && typeof response === 'object' && 'data' in response) {
      const body = (response as { data: unknown }).data
      if (typeof body === 'string' && body.trim()) {
        try {
          const parsed: unknown = JSON.parse(body)
          if (parsed && typeof parsed === 'object') {
            for (const key of ['detail', 'message', 'error']) {
              if (key in parsed) {
                const detail = (parsed as Record<string, unknown>)[key]
                if (typeof detail === 'string' && detail.trim()) {
                  return detail.trim()
                }
              }
            }
          }
        } catch {
          // Keep a plain-text response body as the most useful error detail.
        }
        return body.trim()
      }
      if (body && typeof body === 'object') {
        for (const key of ['detail', 'message', 'error']) {
          if (key in body) {
            const detail = (body as Record<string, unknown>)[key]
            if (typeof detail === 'string' && detail.trim())
              return detail.trim()
          }
        }
      }
    }
  }

  if ('message' in error) {
    const message = (error as { message: unknown }).message
    if (
      typeof message === 'string' &&
      message.trim() &&
      !/^Request failed with status code \d+$/u.test(message.trim())
    ) {
      return message.trim()
    }
  }
  return fallback
}

const instance: AxiosInstance = axios.create({
  baseURL: '/v1/',
  withCredentials: true,
  timeout: 3000000,
})

instance.interceptors.response.use(undefined, (error: unknown) => {
  if (
    axios.isCancel(error) ||
    isBackendUnavailable(error) ||
    // A resumable turn displays its own reconnect alert and retry action.
    (isRequestTimeout(error) &&
      axios.isAxiosError(error) &&
      (error.config?.headers['X-Chat-Server'] ||
        error.config?.url === 'session/browser')) ||
    isModelMemoryFailure(error) ||
    isSpeechCapacityError(error)
  )
    return Promise.reject(error)
  if (axios.isAxiosError<unknown>(error) && error.response) {
    const status = error.response.status
    switch (status) {
      case 400:
      case 409:
      case 410:
      case 422:
        break
      case 401:
        window.dispatchEvent(new Event('session-ended'))
        break
      case 413:
        if (error.config?.url !== 'session/browser')
          showSnackbar(i18n.global.t('requestTooLarge'), 'warning', 4500)
        break
      case 403:
        showSnackbar('Absolutely haram!', 'error', 2500)
        break
      case 404:
        showSnackbar('Page not found!', 'error', 2500)
        break
      case 500:
        showSnackbar('Internal error!', 'error', 2500)
        break
      default:
        showSnackbar(`Unknown error: ${error.message}`, 'error', 2500)
    }
  } else {
    showSnackbar('Did not receive response!', 'error', 2500)
  }

  return Promise.reject(error)
})

export default instance

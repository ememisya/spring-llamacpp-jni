import axios, { type AxiosInstance, type AxiosResponse } from 'axios'
import { getFrontendConfig } from '@/api/frontend-config'
import { showSnackbar } from '@/composables/useSnackbar'

/** Accepts text returned directly by Axios or through an Axios response object. */
export function getTextResponse(response: unknown, operation: string): string {
  const body =
    typeof response === 'string'
      ? response
      : response && typeof response === 'object' && 'data' in response
        ? (response as { data: unknown }).data
        : undefined
  if (typeof body !== 'string') {
    throw new Error(`${operation} returned an unexpected response.`)
  }
  return body
}

/** Unwraps response data whether the interceptor returned it or not. */
export function getResponseBody<T>(response: unknown): T {
  const body =
    response && typeof response === 'object' && 'data' in response
      ? (response as { data: unknown }).data
      : response
  return body as T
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
  timeout: 3000000,
})

export async function configureRequest(): Promise<void> {
  const { apiBaseUrl, apiTimeout } = await getFrontendConfig()
  instance.defaults.baseURL = apiBaseUrl
  instance.defaults.timeout = apiTimeout
}

instance.interceptors.request.use(
  (config) => {
    return config
  },
  (error) => {
    console.error('Request error:', error)
    return Promise.reject(error)
  },
)

instance.interceptors.response.use(
  (response: AxiosResponse) => {
    return response.data
  },
  (error) => {
    if (error.response) {
      const status = error.response.status
      switch (status) {
        case 400:
          break
        case 401:
          showSnackbar('You need to authenticate!', 'error', 2500)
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
  },
)

export default instance

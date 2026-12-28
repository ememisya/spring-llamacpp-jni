import axios, { type AxiosRequestConfig } from 'axios'
import request from './request'

export interface RequestOptions {
  signal?: AbortSignal
  timeout?: number
  bootstrap?: boolean
}

function relativeUrl(url: string): string {
  return url.replace(/^\/v\d+\//, '/')
}

// A dialog may close while its last model, routing or slot edit is still in flight.
const configurationWrites = new Set<Promise<unknown>>()

export async function waitForConfigurationWrites(): Promise<void> {
  while (configurationWrites.size) await Promise.all(configurationWrites)
}

export async function sendRequest<T>(
  config: AxiosRequestConfig & { url: string },
  options: RequestOptions = {},
): Promise<T> {
  const { bootstrap, ...settings } = options
  const client = bootstrap ? axios : request
  const url = bootstrap ? config.url : relativeUrl(config.url)
  // Configuration, turn previews and saves all belong to the same session.
  const response = client.request<T>({
    ...settings,
    ...config,
    url,
    withCredentials: true,
  })
  const writing =
    config.method !== 'GET' &&
    /^\/(model-entries|feature-slots|chat-flow)(?:\/|$)/u.test(url)
  if (writing) configurationWrites.add(response)
  try {
    return (await response).data
  } finally {
    if (writing) configurationWrites.delete(response)
  }
}

export function openEventSource(url: string): EventSource {
  return new EventSource(request.getUri({ url: relativeUrl(url) }), {
    withCredentials: true,
  })
}

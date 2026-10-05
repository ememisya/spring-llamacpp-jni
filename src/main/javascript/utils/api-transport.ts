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

export async function sendRequest<T>(
  config: AxiosRequestConfig & { url: string },
  options: RequestOptions = {},
): Promise<T> {
  const { bootstrap, ...settings } = options
  const client = bootstrap ? axios : request
  const url = bootstrap ? config.url : relativeUrl(config.url)
  const { data } = await client.request<T>({ ...settings, ...config, url })
  return data
}

export function openEventSource(url: string): EventSource {
  return new EventSource(request.getUri({ url: relativeUrl(url) }))
}

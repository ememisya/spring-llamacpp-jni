import { ref } from 'vue'
import { getFrontendConfig } from '@/api/frontend-config'
import type { FrontendConfig } from '@/model/frontend-config'
import { isRecord, isSafeInteger } from './json'
import request from './request'

function validateFrontendConfig(data: unknown): asserts data is FrontendConfig {
  if (
    !isRecord(data) ||
    typeof data.apiBaseUrl !== 'string' ||
    !data.apiBaseUrl.trim() ||
    !isSafeInteger(data.apiTimeout) ||
    data.apiTimeout < 0 ||
    typeof data.serverId !== 'string' ||
    !data.serverId ||
    (data.maxSpeechContexts !== undefined &&
      (!isSafeInteger(data.maxSpeechContexts) || data.maxSpeechContexts < 0))
  ) {
    throw new Error('Invalid frontend configuration')
  }
}

const maxSpeechContexts = ref(0)

export function getMaxSpeechContexts(): number {
  return maxSpeechContexts.value
}

export async function configureRequest(): Promise<string> {
  const config = await getFrontendConfig({ bootstrap: true, timeout: 5000 })
  validateFrontendConfig(config)
  const { apiBaseUrl, apiTimeout, serverId } = config
  maxSpeechContexts.value = config.maxSpeechContexts ?? 0
  request.defaults.baseURL = apiBaseUrl
  request.defaults.timeout = apiTimeout
  return serverId
}

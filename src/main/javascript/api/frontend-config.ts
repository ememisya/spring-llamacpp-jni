import axios from 'axios'

interface FrontendConfig {
  apiBaseUrl: string
  apiTimeout: number
}

export async function getFrontendConfig(): Promise<FrontendConfig> {
  const { data } = await axios.get<FrontendConfig>('/v1/frontend-config', {
    timeout: 5000,
  })
  if (
    typeof data?.apiBaseUrl !== 'string' ||
    !data.apiBaseUrl.trim() ||
    !Number.isInteger(data.apiTimeout) ||
    data.apiTimeout < 0
  ) {
    throw new Error('Invalid frontend configuration')
  }
  return data
}

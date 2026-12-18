import axios from 'axios'
import MockAdapter from 'axios-mock-adapter'
import { expect, it } from 'vitest'
import request from '@/utils/request'
import { configureRequest, getMaxSpeechContexts } from '@/utils/frontend-config'
import { getTurnPreview } from '@/api/chat'
import { getModelEntries } from '@/api/model-entry'

it('configures API requests from the page origin before using the deployment URL', async () => {
  const bootstrap = new MockAdapter(axios)
  const api = new MockAdapter(request)
  const { baseURL, timeout } = request.defaults
  try {
    expect(baseURL).toBe('/v1/')
    bootstrap.onGet('/v1/application-settings').reply(200, {
      apiBaseUrl: 'https://api.example.test/v1/',
      apiTimeout: 0,
      maxSpeechContexts: 12,
      serverId: '11111111-1111-4111-8111-111111111111',
    })
    api.onGet('/model-entries').reply(200, [])
    api.onGet('/chat/turns/abc/preview').reply(200, { text: '' })

    await expect(configureRequest()).resolves.toBe(
      '11111111-1111-4111-8111-111111111111',
    )
    expect(getMaxSpeechContexts()).toBe(12)
    await getModelEntries()
    await getTurnPreview('abc')
    expect(api.history.get[1]?.withCredentials).toBe(true)

    expect(api.history.get[0]).toMatchObject({
      baseURL: 'https://api.example.test/v1/',
      timeout: 0,
    })
  } finally {
    bootstrap.restore()
    api.restore()
    request.defaults.baseURL = baseURL
    request.defaults.timeout = timeout
  }
})

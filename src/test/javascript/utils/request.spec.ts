import axios from 'axios'
import MockAdapter from 'axios-mock-adapter'
import { expect, it } from 'vitest'
import request, { configureRequest } from '@/utils/request'

it('configures API requests from the page origin before using the deployment URL', async () => {
  const bootstrap = new MockAdapter(axios)
  const api = new MockAdapter(request)
  const { baseURL, timeout } = request.defaults
  try {
    expect(baseURL).toBe('/v1/')
    bootstrap.onGet('/v1/frontend-config').reply(200, {
      apiBaseUrl: 'https://api.example.test/v1/',
      apiTimeout: 0,
    })
    api.onGet('/model-entries').reply(200, [])

    await configureRequest()
    await request.get('/model-entries')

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

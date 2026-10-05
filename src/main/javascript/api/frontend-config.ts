// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { FrontendConfig } from '@/model/frontend-config'

/**
 * HTTP GET /v1/application-settings
 * Java method: com.ememisya.llamacpp.controller.FrontendConfigController.getFrontendConfig
 */
export function getFrontendConfig(
  options?: RequestOptions,
): Promise<FrontendConfig> {
  return sendRequest<FrontendConfig>(
    { method: 'GET', url: '/v1/application-settings' },
    options,
  )
}

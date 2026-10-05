// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { FeatureSlots } from '@/domain/feature-slots'
import type { PatchOperation } from '@/model/patch-operation'

/**
 * HTTP GET /v1/feature-slots
 * Java method: com.ememisya.llamacpp.controller.FeatureSlotsController.getFeatureSlots
 */
export function getFeatureSlots(
  options?: RequestOptions,
): Promise<FeatureSlots> {
  return sendRequest<FeatureSlots>(
    { method: 'GET', url: '/v1/feature-slots' },
    options,
  )
}

/**
 * HTTP PATCH /v1/feature-slots
 * Java method: com.ememisya.llamacpp.controller.FeatureSlotsController.patchFeatureSlots
 */
export function patchFeatureSlots(
  patch: PatchOperation[],
  options?: RequestOptions,
): Promise<FeatureSlots> {
  return sendRequest<FeatureSlots>(
    {
      method: 'PATCH',
      url: '/v1/feature-slots',
      data: patch,
      headers: { 'Content-Type': 'application/json-patch+json' },
    },
    options,
  )
}

// Generated from Java during Maven process-classes.

import { sendRequest, type RequestOptions } from '@/utils/api-transport'
import type { VoiceSample } from '@/domain/voice-sample'
import type { VoiceSampleUpload } from '@/model/voice-sample-upload'

/**
 * HTTP DELETE /v1/model-entries/{id}/voice-sample
 * Java method: com.ememisya.llamacpp.controller.VoiceSampleController.deleteVoiceSample
 */
export function deleteVoiceSample(
  id: number,
  options?: RequestOptions,
): Promise<void> {
  return sendRequest<void>(
    {
      method: 'DELETE',
      url: `/v1/model-entries/${encodeURIComponent(id)}/voice-sample`,
    },
    options,
  )
}

/**
 * HTTP GET /v1/model-entries/{id}/voice-sample
 * Java method: com.ememisya.llamacpp.controller.VoiceSampleController.getVoiceSample
 */
export function getVoiceSample(
  id: number,
  options?: RequestOptions,
): Promise<VoiceSample> {
  return sendRequest<VoiceSample>(
    {
      method: 'GET',
      url: `/v1/model-entries/${encodeURIComponent(id)}/voice-sample`,
    },
    options,
  )
}

/**
 * HTTP PUT /v1/model-entries/{id}/voice-sample
 * Java method: com.ememisya.llamacpp.controller.VoiceSampleController.putVoiceSample
 */
export function putVoiceSample(
  id: number,
  upload: VoiceSampleUpload,
  options?: RequestOptions,
): Promise<VoiceSample> {
  return sendRequest<VoiceSample>(
    {
      method: 'PUT',
      url: `/v1/model-entries/${encodeURIComponent(id)}/voice-sample`,
      data: upload,
    },
    options,
  )
}

/**
 * HTTP GET /v1/model-entries/{id}/voice-sample/audio
 * Java method: com.ememisya.llamacpp.controller.VoiceSampleController.getVoiceAudio
 */
export function getVoiceAudio(
  id: number,
  options?: RequestOptions,
): Promise<string> {
  return sendRequest<string>(
    {
      method: 'GET',
      url: `/v1/model-entries/${encodeURIComponent(id)}/voice-sample/audio`,
      responseType: 'text',
    },
    options,
  )
}

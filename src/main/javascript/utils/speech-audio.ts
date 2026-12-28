const maxSilenceSeconds = 0.8
const silenceRmsThreshold = 0.008
const silenceNoiseMultiplier = 2.5
const silenceMaxRmsThreshold = 0.025
const silenceTransientFrames = 5

/** Measures one PCM frame's root-mean-square amplitude. */
function getPcmFrameRms(
  pcmView: DataView,
  firstSample: number,
  sampleCount: number,
): number {
  let sumSquares = 0
  for (let index = firstSample; index < firstSample + sampleCount; index++) {
    const sample = pcmView.getInt16(index * 2, true) / 32_768
    sumSquares += sample * sample
  }
  return Math.sqrt(sumSquares / sampleCount)
}

/** Caps long quiet sections, ignoring short clicks and estimating the noise floor. */
function trimLongPcmSilences(
  pcmBytes: Uint8Array,
  sampleRate: number,
): Uint8Array {
  const silenceFrameSamples = Math.round(sampleRate * 0.01)
  const totalSamples = pcmBytes.byteLength / 2
  const frameCount = Math.ceil(totalSamples / silenceFrameSamples)
  const maxSilenceSamples = Math.round(sampleRate * maxSilenceSeconds)
  const pcmView = new DataView(
    pcmBytes.buffer,
    pcmBytes.byteOffset,
    pcmBytes.byteLength,
  )
  const trimmedBytes = new Uint8Array(pcmBytes.byteLength)
  const frameRms: number[] = []
  for (let start = 0; start < totalSamples; start += silenceFrameSamples) {
    const frameSamples = Math.min(silenceFrameSamples, totalSamples - start)
    frameRms.push(getPcmFrameRms(pcmView, start, frameSamples))
  }

  const sortedRms = [...frameRms].sort((first, second) => first - second)
  const noiseFloor = sortedRms[Math.floor((sortedRms.length - 1) * 0.15)] ?? 0
  const silenceThreshold = Math.min(
    silenceMaxRmsThreshold,
    Math.max(silenceRmsThreshold, noiseFloor * silenceNoiseMultiplier),
  )
  const silentFrames = frameRms.map((rms) => rms <= silenceThreshold)

  // A click or a brief codec artifact should not restart a long quiet run.
  for (let index = 0; index < frameCount;) {
    if (silentFrames[index]) {
      index++
      continue
    }
    const start = index
    while (index < frameCount && !silentFrames[index]) index++
    const isShortInteriorTransient =
      start > 0 &&
      index < frameCount &&
      silentFrames[start - 1] &&
      silentFrames[index] &&
      index - start <= silenceTransientFrames
    if (isShortInteriorTransient) {
      silentFrames.fill(true, start, index)
    }
  }

  let writtenSamples = 0
  let silenceSamples = 0

  for (
    let frame = 0, start = 0;
    start < totalSamples;
    frame++, start += silenceFrameSamples
  ) {
    const frameSamples = Math.min(silenceFrameSamples, totalSamples - start)
    const isSilent = silentFrames[frame]
    const retainedSamples = isSilent
      ? Math.max(0, Math.min(frameSamples, maxSilenceSamples - silenceSamples))
      : frameSamples

    if (retainedSamples > 0) {
      const sourceStart = start * 2
      const sourceEnd = sourceStart + retainedSamples * 2
      trimmedBytes.set(
        pcmBytes.subarray(sourceStart, sourceEnd),
        writtenSamples * 2,
      )
      writtenSamples += retainedSamples
    }
    silenceSamples = isSilent ? silenceSamples + frameSamples : 0
  }

  return trimmedBytes.subarray(0, writtenSamples * 2)
}

function decodePcm(base64Pcm: string, sampleRate: number): Uint8Array {
  const encoded = base64Pcm
    .trim()
    .replace(/^data:[^,]*,/, '')
    .replace(/\s/g, '')
  const binary = window.atob(encoded)
  if (!binary.length || binary.length % 2 !== 0) {
    throw new Error('TTS returned invalid 16-bit PCM audio')
  }

  return trimLongPcmSilences(
    Uint8Array.from(binary, (character) => character.charCodeAt(0)),
    sampleRate,
  )
}

/** Trims long silences and joins one or more PCM clips into a single WAV. */
export function decodeSpeechAudio(
  base64Pcm: string | string[],
  sampleRate: number,
): Blob {
  const chunks = (typeof base64Pcm === 'string' ? [base64Pcm] : base64Pcm).map(
    (pcm) => decodePcm(pcm, sampleRate),
  )
  const pcmLength = chunks.reduce((total, chunk) => total + chunk.length, 0)
  const wavBuffer = new ArrayBuffer(44 + pcmLength)
  const wavView = new DataView(wavBuffer)
  const writeFourCc = (offset: number, value: string) => {
    for (let index = 0; index < value.length; index++) {
      wavView.setUint8(offset + index, value.charCodeAt(index))
    }
  }

  writeFourCc(0, 'RIFF')
  wavView.setUint32(4, 36 + pcmLength, true)
  writeFourCc(8, 'WAVE')
  writeFourCc(12, 'fmt ')
  wavView.setUint32(16, 16, true)
  wavView.setUint16(20, 1, true)
  wavView.setUint16(22, 1, true)
  wavView.setUint32(24, sampleRate, true)
  wavView.setUint32(28, sampleRate * 2, true)
  wavView.setUint16(32, 2, true)
  wavView.setUint16(34, 16, true)
  writeFourCc(36, 'data')
  wavView.setUint32(40, pcmLength, true)
  const pcm = new Uint8Array(wavBuffer, 44)
  let offset = 0
  for (const chunk of chunks) {
    pcm.set(chunk, offset)
    offset += chunk.length
  }

  return new Blob([wavBuffer], { type: 'audio/wav' })
}

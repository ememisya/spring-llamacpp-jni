const parlerSampleRate = 44_100
const parlerMaxSilenceSeconds = 0.8
const silenceFrameSamples = Math.round(parlerSampleRate * 0.01)
const silenceRmsThreshold = 0.008
const silenceNoiseMultiplier = 2.5
const silenceMaxRmsThreshold = 0.025
const silenceTransientFrames = 5

const exceptionMap: Record<string, string> = {
  tv: 'tee-vee',
  '600xlr': 'six-hundred excel-hour',
  ethanol: 'ethen-nawl',
  karaoke: 'cara-oakey',
  username: 'user-name',
  modem: 'mode-em',
  atari: 'a-tahree',
  m80: 'em-eighty',
  download: 'down-load',
  amiga: 'ah-meega',
  generator: 'gen-erator',
}

const commonUppercaseWords = new Set(
  `about after again all also am an and any are as at back be because been before being between both but by can come could day did do does down each even first for from get go good had has have he hello her here him his how i if in into is it its just know like look made make many may me more most much my new no not now of off on one only or other our out over people said same see she so some still such take than that the their them then there these they thing think this those through time to too up us use very want was way we well were what when where which who why will with work world would you your`.split(
    ' ',
  ),
)

const letterNames: Record<string, string> = {
  A: 'ay',
  B: 'bee',
  C: 'see',
  D: 'dee',
  E: 'ee',
  F: 'ef',
  G: 'gee',
  H: 'aitch',
  I: 'eye',
  J: 'jay',
  K: 'kay',
  L: 'el',
  M: 'em',
  N: 'en',
  O: 'oh',
  P: 'pee',
  Q: 'cue',
  R: 'ar',
  S: 'es',
  T: 'tee',
  U: 'you',
  V: 'vee',
  W: 'double-you',
  X: 'ex',
  Y: 'why',
  Z: 'zee',
}

const ones = [
  'zero',
  'one',
  'two',
  'three',
  'four',
  'five',
  'six',
  'seven',
  'eight',
  'nine',
  'ten',
  'eleven',
  'twelve',
  'thirteen',
  'fourteen',
  'fifteen',
  'sixteen',
  'seventeen',
  'eighteen',
  'nineteen',
]
const tens: Record<number, string> = {
  20: 'twenty',
  30: 'thirty',
  40: 'forty',
  50: 'fifty',
  60: 'sixty',
  70: 'seventy',
  80: 'eighty',
  90: 'ninety',
}

function numberToWords(value: number): string {
  if (value < 20) return ones[value] ?? String(value)
  if (value < 100) {
    const ten = Math.floor(value / 10) * 10
    return `${tens[ten]}${value % 10 ? `-${ones[value % 10]}` : ''}`
  }
  if (value < 1_000) {
    const hundreds = Math.floor(value / 100)
    const remainder = value % 100
    return `${ones[hundreds]}-hundred${remainder ? ` ${numberToWords(remainder)}` : ''}`
  }
  if (value < 1_000_000) {
    const thousands = Math.floor(value / 1_000)
    const remainder = value % 1_000
    return `${numberToWords(thousands)}-thousand${remainder ? ` ${numberToWords(remainder)}` : ''}`
  }
  if (value < 1_000_000_000) {
    const millions = Math.floor(value / 1_000_000)
    const remainder = value % 1_000_000
    return `${numberToWords(millions)}-million${remainder ? ` ${numberToWords(remainder)}` : ''}`
  }
  return String(value)
}

function speakYear(value: number): string {
  if (value >= 1_000 && value <= 1_999) {
    const first = Math.floor(value / 100)
    const last = value % 100
    return `${numberToWords(first)}-${last ? numberToWords(last) : 'hundred'}`
  }
  if (value >= 2_000 && value <= 2_099) {
    const remainder = value - 2_000
    return `two-thousand${remainder ? ` ${numberToWords(remainder)}` : ''}`
  }
  return numberToWords(value)
}

function speakAcronym(value: string): string {
  return [...value].map((letter) => letterNames[letter]).join('-')
}

function speakPluralAcronym(value: string): string {
  const letters = [...value.slice(0, -1)]
  const spoken = letters.map((letter) => letterNames[letter])
  const last = spoken.length - 1
  if (spoken[last] === 'aitch') spoken[last] = 'aitches'
  else if (spoken[last] === 'ee') spoken[last] = 'ees'
  else spoken[last] += 's'
  return spoken.join('-')
}

/** Applies the pronunciation and punctuation rules used before Parler sentence splitting. */
export function normalizeParlerText(text: string): string {
  let normalized = text
    .replace(/[“”]/g, '"')
    .replace(/[’‘`´]/g, "'")
    .replace(/…|\.{3,}/g, ',')

  const exceptionPattern = new RegExp(
    `\\b(${Object.keys(exceptionMap)
      .map(escapeRegExp)
      .sort((a, b) => b.length - a.length)
      .join('|')})([a-z]*)\\b`,
    'gi',
  )
  normalized = normalized.replace(
    exceptionPattern,
    (_match, key: string, suffix: string) => {
      return `${exceptionMap[key.toLowerCase()]}${suffix}`
    },
  )

  normalized = normalized.replace(/\b[A-Z]{2,}\b/g, (word) =>
    commonUppercaseWords.has(word.toLowerCase()) ? word.toLowerCase() : word,
  )

  normalized = normalized.replace(
    /\b(\d{1,4})BC\b/gi,
    (_match, digits: string) => `${speakYear(Number(digits))} bee-see`,
  )
  normalized = normalized.replace(
    /\b(\d+)([A-Z]{2,})\b/g,
    (_match, digits: string, acronym: string) =>
      `${numberToWords(Number(digits))} ${speakAcronym(acronym)}`,
  )
  normalized = normalized.replace(
    /\b(1\d{3}|20\d{2})\b/g,
    (_match, digits: string) => speakYear(Number(digits)),
  )
  normalized = normalized.replace(/\b\d+\b/g, (digits) =>
    numberToWords(Number(digits)),
  )
  normalized = normalized.replace(
    /\b([A-Z])\/([A-Z])\b/g,
    (_match, first: string, second: string) =>
      `${letterNames[first]} ${letterNames[second]}`,
  )
  normalized = normalized.replace(
    /\b([A-Z]{2,})s\b/g,
    (_match, acronym: string) => speakPluralAcronym(`${acronym}s`),
  )
  normalized = normalized.replace(/\b[A-Z]{2,}\b/g, (acronym) =>
    speakAcronym(acronym),
  )

  normalized = normalized
    .replace(/;/g, '.')
    .replace(/[?!]+/g, '.')
    .replace(/,+/g, ',')
    .replace(/\.+/g, '.')
    .replace(/,+\s*$/g, '.')
  return normalized
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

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
function trimLongPcmSilences(pcmBytes: Uint8Array): Uint8Array {
  const totalSamples = pcmBytes.byteLength / 2
  const frameCount = Math.ceil(totalSamples / silenceFrameSamples)
  const maxSilenceSamples = Math.round(
    parlerSampleRate * parlerMaxSilenceSeconds,
  )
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

/** Keeps Parler input to words, whitespace, periods, commas, and possessive 's. */
export function sanitizeParlerText(text: string): string {
  const possessiveMarker = '\uE000'

  return text
    .replace(/[’‘]/g, "'")
    .replace(/([\p{L}\p{N}])'s\b/giu, `$1${possessiveMarker}`)
    .replace(/[^\p{L}\p{N}\s.,\uE000]/gu, ' ')
    .replace(new RegExp(possessiveMarker, 'g'), "'s")
    .replace(/\s+/g, ' ')
    .replace(/\s+([.,])/g, '$1')
    .trim()
}

function splitParlerInputSentences(text: string): string[] {
  const explicitBoundary = '\uE001'
  const separatedText = text
    .replace(/[—–]/gu, explicitBoundary)
    .replace(/\s+-\s+/gu, explicitBoundary)

  return separatedText.split(explicitBoundary).flatMap((part) => {
    if (typeof Intl.Segmenter === 'function') {
      return Array.from(
        new Intl.Segmenter(undefined, { granularity: 'sentence' }).segment(
          part,
        ),
        ({ segment }) => segment,
      )
    }
    return part.match(/[^.!?]+(?:[.!?]+["'’”)]*|$)/gu) ?? []
  })
}

/** Treats all-caps sentences as shouts while preserving standalone acronyms. */
function isAllCapsShout(sentence: string): boolean {
  const letters = sentence.match(/\p{L}/gu) ?? []
  const words = sentence.match(/\p{L}+/gu) ?? []
  if (words.length < 2 || letters.length === 0) return false

  const uppercaseCount = letters.filter(
    (letter) =>
      letter === letter.toUpperCase() && letter !== letter.toLowerCase(),
  ).length
  return uppercaseCount / letters.length >= 0.9
}

/** Splits a normalized sentence at word boundaries to stay within Parler's limit. */
function splitLongParlerSentence(sentence: string): string[] {
  const maxCharacters = 256
  const chunks: string[] = []
  let remaining = sentence.trim()

  while (remaining.length > maxCharacters) {
    let splitAt = remaining.lastIndexOf(' ', maxCharacters - 1)
    if (splitAt <= 0) splitAt = maxCharacters - 1
    const chunk = remaining
      .slice(0, splitAt)
      .trim()
      .replace(/[.,]+$/u, '')
    if (chunk) chunks.push(`${chunk}.`)
    remaining = remaining.slice(splitAt).trim()
  }

  const finalChunk = remaining.replace(/[.,]+$/u, '')
  if (finalChunk) chunks.push(`${finalChunk}.`)
  return chunks
}

/** Splits, normalizes, and caps Parler input sentences at 128 characters. */
export function sanitizeParlerSentences(text: string): string[] {
  return splitParlerInputSentences(text).flatMap((segment) => {
    const shoutNormalized = isAllCapsShout(segment)
      ? segment.toLowerCase()
      : segment
    const sentence = sanitizeParlerText(
      normalizeParlerText(shoutNormalized),
    ).toLowerCase()
    if (!sentence) return []

    const withClosingPeriod = sentence.replace(/,+$/u, '')
    const normalizedSentence = withClosingPeriod.endsWith('.')
      ? withClosingPeriod
      : `${withClosingPeriod}.`
    return splitLongParlerSentence(normalizedSentence)
  })
}

/** Trims long silences and wraps Parler's base64 mono PCM in a 16-bit WAV. */
export function decodeParlerAudio(base64Pcm: string): Blob {
  const encoded = base64Pcm
    .trim()
    .replace(/^data:[^,]*,/, '')
    .replace(/\s/g, '')
  const binary = window.atob(encoded)
  if (!binary.length || binary.length % 2 !== 0) {
    throw new Error('TTS returned invalid 16-bit PCM audio')
  }

  const pcmBytes = Uint8Array.from(binary, (character) =>
    character.charCodeAt(0),
  )
  const trimmedPcmBytes = trimLongPcmSilences(pcmBytes)
  const wavBuffer = new ArrayBuffer(44 + trimmedPcmBytes.length)
  const wavView = new DataView(wavBuffer)
  const writeFourCc = (offset: number, value: string) => {
    for (let index = 0; index < value.length; index++) {
      wavView.setUint8(offset + index, value.charCodeAt(index))
    }
  }

  writeFourCc(0, 'RIFF')
  wavView.setUint32(4, 36 + trimmedPcmBytes.length, true)
  writeFourCc(8, 'WAVE')
  writeFourCc(12, 'fmt ')
  wavView.setUint32(16, 16, true)
  wavView.setUint16(20, 1, true)
  wavView.setUint16(22, 1, true)
  wavView.setUint32(24, parlerSampleRate, true)
  wavView.setUint32(28, parlerSampleRate * 2, true)
  wavView.setUint16(32, 2, true)
  wavView.setUint16(34, 16, true)
  writeFourCc(36, 'data')
  wavView.setUint32(40, trimmedPcmBytes.length, true)
  new Uint8Array(wavBuffer, 44).set(trimmedPcmBytes)

  return new Blob([wavBuffer], { type: 'audio/wav' })
}

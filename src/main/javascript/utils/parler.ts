import type { SpeechScope } from '@/domain'

const parlerSampleRate = 44_100
const parlerMaxClipCharacters = 256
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

const sentenceSegmenter =
  typeof Intl.Segmenter === 'function'
    ? new Intl.Segmenter(undefined, { granularity: 'sentence' })
    : null

export function splitSentences(text: string) {
  if (sentenceSegmenter) {
    return Array.from(
      sentenceSegmenter.segment(text),
      ({ segment, index }) => ({
        segment,
        start: index,
      }),
    )
  }
  return Array.from(
    text.matchAll(/[^.!?]+(?:[.!?]+["'’”)]*|$)/gu),
    (match) => ({ segment: match[0], start: match.index }),
  )
}

function splitParlerInputSentences(text: string) {
  let offset = 0
  return text.split(/([—–]|\s+-\s+)/gu).flatMap((part, index) => {
    const start = offset
    offset += part.length
    if (index % 2 !== 0) return []
    return splitSentences(part).map((sentence) => ({
      ...sentence,
      start: start + sentence.start,
    }))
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
function splitLongParlerSentence(sentence: string) {
  const chunks: { text: string; end: number }[] = []
  let start = 0

  while (sentence.length - start > parlerMaxClipCharacters) {
    let end = sentence.lastIndexOf(' ', start + parlerMaxClipCharacters - 1)
    if (end <= start) end = start + parlerMaxClipCharacters - 1
    const chunk = sentence
      .slice(start, end)
      .trim()
      .replace(/[.,]+$/u, '')
    if (chunk) chunks.push({ text: `${chunk}.`, end })
    start = sentence[end] === ' ' ? end + 1 : end
  }

  const finalChunk = sentence.slice(start).replace(/[.,]+$/u, '')
  if (finalChunk) chunks.push({ text: `${finalChunk}.`, end: sentence.length })
  return chunks
}

interface ParlerClip {
  text: string
  sourceEnd: number
  continuesSentence?: boolean
}

/** Pairs each spoken clip with the end of its portion of the original reply. */
export function prepareParlerClips(text: string): ParlerClip[] {
  const clips = splitParlerInputSentences(text).flatMap(
    ({ segment, start }) => {
      const shout = isAllCapsShout(segment)
      const normalize = (value: string) =>
        sanitizeParlerText(
          normalizeParlerText(shout ? value.toLowerCase() : value),
        ).toLowerCase()
      const sentence = normalize(segment)
      if (!sentence) return []

      const withClosingPeriod = sentence.replace(/,+$/u, '')
      const normalizedSentence = withClosingPeriod.endsWith('.')
        ? withClosingPeriod
        : `${withClosingPeriod}.`
      const chunks = splitLongParlerSentence(normalizedSentence)
      const [firstChunk] = chunks
      if (chunks.length === 1 && firstChunk)
        return [{ text: firstChunk.text, sourceEnd: start + segment.length }]

      // Pronunciation changes can expand a word or number. Only highlight whole source words
      // whose normalized text falls within a finished clip.
      const words = Array.from(
        segment.matchAll(/\S+/gu),
        (word) => word.index + word[0].length,
      )
      let word = 0
      return chunks.map((chunk, index) => {
        const continuesSentence = index > 0
        if (index === chunks.length - 1)
          return {
            text: chunk.text,
            sourceEnd: start + segment.length,
            continuesSentence,
          }
        while (
          word < words.length &&
          normalize(segment.slice(0, words[word])).length <= chunk.end
        )
          word++
        return {
          text: chunk.text,
          sourceEnd: start + (words[word - 1] ?? 0),
          continuesSentence,
        }
      })
    },
  )
  const last = clips.at(-1)
  if (last) last.sourceEnd = text.length
  return clips
}

interface ParlerSentence {
  source: string
  start: number
  end: number
  clips: ParlerClip[]
}

/** Keeps original sentences for GoEmotion and sanitized clips for Parler. */
export function prepareParlerSentences(text: string): ParlerSentence[] {
  const sentences = splitSentences(text).flatMap(({ segment, start }) => {
    const clips = prepareParlerClips(segment).map((clip) => ({
      ...clip,
      sourceEnd: start + clip.sourceEnd,
    }))
    if (!clips.length) return []
    const source = segment.trim()
    const sourceStart = start + segment.length - segment.trimStart().length
    return [
      { source, start: sourceStart, end: sourceStart + source.length, clips },
    ]
  })
  const last = sentences.at(-1)?.clips.at(-1)
  if (last) last.sourceEnd = text.length
  return sentences
}

export interface ParlerSpeechClip extends ParlerClip {
  description: string | undefined
}

/** Packs compatible text into a single Parler input where its size and conditioning allow. */
export function planParlerClips(
  sentences: ParlerSentence[],
  descriptions: (string | undefined)[],
  scope: SpeechScope,
): ParlerSpeechClip[] {
  const clips: ParlerSpeechClip[] = []
  for (const [index, sentence] of sentences.entries()) {
    const description = descriptions[index]
    for (const clip of sentence.clips) {
      const previous = clips.at(-1)
      if (
        scope === 'PER_RESPONSE' &&
        previous &&
        previous.description === description &&
        previous.text.length + 1 + clip.text.length <= parlerMaxClipCharacters
      ) {
        previous.text += ` ${clip.text}`
        previous.sourceEnd = clip.sourceEnd
      } else {
        clips.push({ ...clip, description })
      }
    }
  }
  return clips
}

function decodeParlerPcm(base64Pcm: string): Uint8Array {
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
  )
}

/** Trims long silences and joins one or more pieces of Parler's PCM into a single WAV. */
export function decodeParlerAudio(base64Pcm: string | string[]): Blob {
  const chunks = (typeof base64Pcm === 'string' ? [base64Pcm] : base64Pcm).map(
    decodeParlerPcm,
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
  wavView.setUint32(24, parlerSampleRate, true)
  wavView.setUint32(28, parlerSampleRate * 2, true)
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

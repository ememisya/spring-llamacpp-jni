import { splitSentences } from './sentences'
import type { SpokenClip } from './speech'

export const normalizedClipLimit = 256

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
export function normalizeSpeechText(text: string): string {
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

/** Keeps Parler input to words, whitespace, periods, commas, and possessive 's. */
export function sanitizeSpeechText(text: string): string {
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

function splitInputSentences(text: string) {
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
function splitLongSentence(sentence: string) {
  const chunks: { text: string; end: number }[] = []
  let start = 0

  while (sentence.length - start > normalizedClipLimit) {
    let end = sentence.lastIndexOf(' ', start + normalizedClipLimit - 1)
    if (end <= start) end = start + normalizedClipLimit - 1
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

/** Pairs each spoken clip with the end of its portion of the original reply. */
export function prepareNormalizedClips(text: string): SpokenClip[] {
  const clips = splitInputSentences(text).flatMap(({ segment, start }) => {
    const shout = isAllCapsShout(segment)
    const normalize = (value: string) =>
      sanitizeSpeechText(
        normalizeSpeechText(shout ? value.toLowerCase() : value),
      ).toLowerCase()
    const sentence = normalize(segment)
    if (!sentence) return []

    const withClosingPeriod = sentence.replace(/,+$/u, '')
    const normalizedSentence = withClosingPeriod.endsWith('.')
      ? withClosingPeriod
      : `${withClosingPeriod}.`
    const chunks = splitLongSentence(normalizedSentence)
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
  })
  const last = clips.at(-1)
  if (last) last.sourceEnd = text.length
  return clips
}

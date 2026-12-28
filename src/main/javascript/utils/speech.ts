import type { ModelPurpose, SpeechScope } from '@/domain'
import {
  normalizedClipLimit,
  prepareNormalizedClips,
} from './speech-normalization'
import { splitSentences } from './sentences'

export interface SpokenClip {
  text: string
  sourceEnd: number
  continuesSentence?: boolean
}

const verbatimClipLimit = 180

/** Preserve punctuation and casing for the model tokenizer and keep long sentences manageable. */
function prepareVerbatimClips(segment: string): SpokenClip[] {
  const clips: SpokenClip[] = []
  if (!/[\p{L}\p{N}]/u.test(segment)) return clips
  let start = 0
  while (start < segment.length) {
    let end = Math.min(start + verbatimClipLimit, segment.length)
    if (end < segment.length) {
      const space = segment.lastIndexOf(' ', end)
      if (space > start) end = space
      else if (/[\uD800-\uDBFF]/u.test(segment[end - 1]!)) end--
    }
    const text = segment.slice(start, end).trim()
    if (text)
      clips.push({ text, sourceEnd: end, continuesSentence: clips.length > 0 })
    start = end
    while (segment[start] === ' ') start++
  }
  return clips
}

const projectedSpeech = {
  sampleRate: 24_000,
  maxCharacters: verbatimClipLimit,
  descriptions: false,
  prepareClips: prepareVerbatimClips,
} as const

export const speechEngines = [
  {
    purpose: 'TTS',
    projector: null,
    label: 'ttsModelPurpose',
    sampleRate: 44_100,
    maxCharacters: normalizedClipLimit,
    descriptions: true,
    prepareClips: prepareNormalizedClips,
  },
  {
    ...projectedSpeech,
    purpose: 'POCKET_TTS',
    label: 'pocketTtsModelPurpose',
    projector: {
      purpose: 'POCKET_TTS_PROJECTOR',
      field: 'pocketTtsProjectorId',
      label: 'pocketTtsProjector',
    },
  },
  {
    ...projectedSpeech,
    purpose: 'QWEN3_TTS',
    label: 'qwen3TtsModelPurpose',
    projector: {
      purpose: 'QWEN3_TTS_PROJECTOR',
      field: 'qwen3TtsProjectorId',
      label: 'qwen3TtsProjector',
    },
  },
] as const

export const speechProjectors = speechEngines.flatMap(({ projector }) =>
  projector ? [projector] : [],
)

export type SpeechEngine = (typeof speechEngines)[number]

export function speechEngine(purpose?: ModelPurpose) {
  return speechEngines.find((engine) => engine.purpose === purpose)
}

interface SpeechSentence {
  source: string
  clips: SpokenClip[]
}

/** Keeps original sentences for GoEmotion and the corresponding spoken clips. */
export function prepareSpeechSentences(
  text: string,
  engine: SpeechEngine,
): SpeechSentence[] {
  const sentences = splitSentences(text).flatMap(({ segment, start }) => {
    const clips = engine.prepareClips(segment).map((clip) => ({
      ...clip,
      sourceEnd: start + clip.sourceEnd,
    }))
    if (!clips.length) return []
    const source = segment.trim()
    return [{ source, clips }]
  })
  const last = sentences.at(-1)?.clips.at(-1)
  if (last) last.sourceEnd = text.length
  return sentences
}

export interface SpeechClip extends SpokenClip {
  description: string | undefined
}

/** Packs compatible text into one speech clip where its size and conditioning allow. */
export function planSpeechClips(
  sentences: SpeechSentence[],
  descriptions: (string | undefined)[],
  scope: SpeechScope,
  engine: SpeechEngine,
): SpeechClip[] {
  const clips: SpeechClip[] = []
  for (const [index, sentence] of sentences.entries()) {
    const description = engine.descriptions ? descriptions[index] : undefined
    for (const clip of sentence.clips) {
      const previous = clips.at(-1)
      if (
        scope === 'PER_RESPONSE' &&
        previous &&
        previous.description === description &&
        previous.text.length + 1 + clip.text.length <= engine.maxCharacters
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

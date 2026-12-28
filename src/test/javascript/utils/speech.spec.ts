import { describe, expect, it } from 'vitest'
import {
  planSpeechClips,
  prepareSpeechSentences,
  speechEngine,
} from '@/utils/speech'

describe.each(['POCKET_TTS', 'QWEN3_TTS'] as const)(
  '%s clip planning',
  (purpose) => {
    const engine = speechEngine(purpose)!

    it('preserves casing and punctuation and ignores Parler descriptions', () => {
      const reply = 'Is it 2026? Yes, it is!'
      const sentences = prepareSpeechSentences(reply, engine)
      const clips = planSpeechClips(
        sentences,
        ['one', 'two'],
        'PER_RESPONSE',
        engine,
      )
      expect(clips).toHaveLength(1)
      expect(clips[0].text).toBe(reply)
      expect(clips[0].description).toBeUndefined()
      expect(clips[0].sourceEnd).toBe(reply.length)
    })

    it('splits long sentences at word boundaries and preserves progress offsets', () => {
      const reply = 'Hello '.repeat(50) + 'world!'
      const sentences = prepareSpeechSentences(reply, engine)
      const clips = planSpeechClips(sentences, [], 'PER_SENTENCE', engine)
      expect(clips).toHaveLength(2)
      expect(clips.map(({ text }) => text).join(' ')).toBe(reply)
      expect(reply.slice(0, clips[0].sourceEnd)).toBe(clips[0].text)
      expect(clips[1].continuesSentence).toBe(true)
      expect(clips[1].sourceEnd).toBe(reply.length)
    })

    it('keeps surrogate pairs together when a word exceeds the clip limit', () => {
      const start = 'x'.repeat(engine.maxCharacters - 1)
      const end = '🌎world'
      expect(engine.prepareClips(start + end).map(({ text }) => text)).toEqual([
        start,
        end,
      ])
    })
  },
)

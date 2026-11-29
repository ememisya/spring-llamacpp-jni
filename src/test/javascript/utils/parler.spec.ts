import { describe, expect, it } from 'vitest'
import {
  decodeParlerAudio,
  normalizeParlerText,
  sanitizeParlerSentences,
  sanitizeParlerText,
} from '@/utils/parler'
import { blobToDataUrl } from '@/utils/blob'

function encodeBase64(bytes: Uint8Array): string {
  let binary = ''
  const chunkSize = 0x8000
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize))
  }
  return btoa(binary)
}

describe('Parler utilities', () => {
  it('keeps periods, commas, and possessive apostrophe-s while removing other punctuation', () => {
    expect(sanitizeParlerText('James’s “excellent”—day! It’s sunny.')).toBe(
      "James's excellent day It's sunny.",
    )
  })

  it('splits and sanitizes each sentence while adding a closing period', () => {
    expect(
      sanitizeParlerSentences(
        'First sentence! “Second sentence?” Third, sentence',
      ),
    ).toEqual(['first sentence.', 'second sentence.', 'third, sentence.'])
  })

  it('normalizes ellipses, numbers, years, acronyms, and pronunciation exceptions', () => {
    expect(normalizeParlerText('NASA found 42 TVs in 1986...')).toBe(
      'en-ay-es-ay found forty-two tee-vees in nineteen-eighty-six.',
    )
    expect(sanitizeParlerSentences('HELLO... WORLD?')).toEqual([
      'hello.',
      'world.',
    ])
  })

  it('splits on dashes and lowers shouted sentences', () => {
    expect(
      sanitizeParlerSentences(
        'First thought - second thought. THIS IS A SHOUT!',
      ),
    ).toEqual(['first thought.', 'second thought.', 'this is a shout.'])

    const longSentence = sanitizeParlerSentences('word '.repeat(30))
    expect(longSentence).toHaveLength(1)
    expect(longSentence[0].length).toBeLessThanOrEqual(256)

    expect(
      sanitizeParlerSentences(
        'She said softly... until finally - SHE COMES CRASHING DOWN HIS NAME TERRIFIEDLY SHOUTED AGAINst HER LIPS!',
      ),
    ).toEqual([
      'she said softly, until finally.',
      'she comes crashing down his name terrifiedly shouted against her lips.',
    ])
  })

  it('wraps Parler PCM bytes in a mono 16-bit WAV', () => {
    const wav = decodeParlerAudio('AQI=')
    return wav.arrayBuffer().then((buffer) => {
      const bytes = new Uint8Array(buffer)
      const header = new TextDecoder().decode(bytes.slice(0, 4))
      const view = new DataView(buffer)

      expect(header).toBe('RIFF')
      expect(new TextDecoder().decode(bytes.slice(8, 12))).toBe('WAVE')
      expect(view.getUint32(24, true)).toBe(44_100)
      expect(view.getUint16(22, true)).toBe(1)
      expect(view.getUint16(34, true)).toBe(16)
      expect(Array.from(bytes.slice(44))).toEqual([1, 2])
    })
  })

  it('trims long pauses despite low background noise and brief clicks', async () => {
    const sampleRate = 44_100
    const samples = new Int16Array(sampleRate * 1.5).fill(500)
    for (const time of [0.3, 0.6, 0.9, 1.2, 1.4]) {
      samples[Math.round(sampleRate * time)] = 20_000
    }
    const pcmBytes = new Uint8Array(samples.buffer)
    const wav = decodeParlerAudio(encodeBase64(pcmBytes))
    const view = new DataView(await wav.arrayBuffer())

    expect(view.getUint32(40, true)).toBe(sampleRate * 0.8 * 2)
  })

  it('rejects odd-length PCM data', () => {
    expect(() => decodeParlerAudio('AQ==')).toThrow('invalid 16-bit PCM')
  })

  it('converts a Blob to a data URL', async () => {
    await expect(
      blobToDataUrl(new Blob(['hello'], { type: 'text/plain' })),
    ).resolves.toBe('data:text/plain;base64,aGVsbG8=')
  })
})

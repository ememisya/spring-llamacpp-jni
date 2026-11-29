import type { GoEmotionClassifier } from '@/types'

const emotionToneWords: Record<string, string> = {
  admiration: 'admiring',
  amusement: 'amused',
  anger: 'angry',
  annoyance: 'annoyed',
  approval: 'approving',
  caring: 'caring',
  confusion: 'confused',
  curiosity: 'curious',
  desire: 'desirous',
  disappointment: 'disappointed',
  disapproval: 'disapproving',
  disgust: 'disgusted',
  embarrassment: 'embarrassed',
  excitement: 'excited',
  fear: 'fearful',
  gratitude: 'grateful',
  grief: 'grieving',
  joy: 'happy',
  love: 'loving',
  nervousness: 'nervous',
  optimism: 'optimistic',
  pride: 'proud',
  realization: 'reflective',
  relief: 'relieved',
  remorse: 'remorseful',
  sadness: 'sad',
  surprise: 'surprised',
  neutral: 'neutral',
}

/** Selects the highest or second-highest emotion and converts it to a TTS adjective. */
export function getDominantEmotionTone(
  emotion: GoEmotionClassifier,
  ignoreTopEmotion = false,
): string {
  const scores = Object.entries(emotion).filter(
    (entry): entry is [string, number] =>
      typeof entry[1] === 'number' && Number.isFinite(entry[1]),
  )
  if (scores.length === 0) {
    throw new Error('BERT returned no valid emotion scores.')
  }
  scores.sort((first, second) => second[1] - first[1])
  const selectedIndex = ignoreTopEmotion && scores.length > 1 ? 1 : 0
  const [label] = scores[selectedIndex]
  return emotionToneWords[label.toLowerCase()] ?? label.toLowerCase()
}

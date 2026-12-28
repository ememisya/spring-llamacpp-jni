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

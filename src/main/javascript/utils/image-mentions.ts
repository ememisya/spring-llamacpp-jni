export interface ReferenceImage {
  name: string
  url: string
}

export function referenceId(index: number) {
  return `@image${index + 1}`
}

// Match whole IDs only. Keep emails and unrelated handles as literal text.
const mention = /(?<![\p{L}\p{N}_@])@image(\d+(?![\p{L}\p{N}_])|\?)/giu

export function imageMentionAt(prompt: string, caret: number) {
  for (const match of prompt.matchAll(mention)) {
    const start = match.index
    const end = start + match[0].length
    if (caret >= start && caret <= end) return { start, end }
  }
  return undefined
}

export function hasImageMention(prompt: string, index: number) {
  return Array.from(prompt.matchAll(mention)).some(
    (match) => match[1] === String(index + 1),
  )
}

export function removeImageMention(prompt: string, index: number) {
  return prompt.replace(mention, (id, digits: string) => {
    if (digits === '?' || digits.startsWith('0') || digits.length > 2) return id
    const position = Number(digits) - 1
    if (position === index) return '@image?'
    return position > index ? referenceId(position - 1) : id
  })
}

export function missingImageMention(prompt: string, count: number) {
  for (const match of prompt.matchAll(mention)) {
    const id = match[1]!
    if (id === '?' || id.startsWith('0') || Number(id) > count) return match[0]
  }
  return undefined
}

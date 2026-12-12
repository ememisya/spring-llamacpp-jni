import type { ChatMessage } from '@/types'

export type TranscriptFormat = 'json' | 'txt'

export function formatTranscript(
  messages: readonly ChatMessage[],
  format: TranscriptFormat,
): string {
  if (format === 'json') return JSON.stringify(messages, null, 2) + '\n'
  const headings = { assistant: 'AI:', user: 'U:', system: 'System:' }
  return messages
    .map(({ role, content }) => `${headings[role]}\n${content}`)
    .join('\n\n')
}

export function downloadTranscript(
  messages: readonly ChatMessage[],
  format: TranscriptFormat,
): void {
  const mimeType = format === 'json' ? 'application/json' : 'text/plain'
  const objectUrl = URL.createObjectURL(
    new Blob([formatTranscript(messages, format)], {
      type: `${mimeType};charset=utf-8`,
    }),
  )
  const link = document.createElement('a')
  link.href = objectUrl
  link.download = `chat-transcript.${format}`
  document.body.append(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(objectUrl), 0)
}

import {
  isImageMessage,
  type ChatMessage,
  type ChatMessageId,
} from '@/types/chat-message'
import type { ChatRequest, ChatSummaryGroup } from '@/model'
import type { SummaryDetails } from '@/domain'

export interface ChatSummary {
  id: string
  content: string
  messageIds: ChatMessageId[]
  details?: SummaryDetails
}

type Prompt = ChatRequest['messages']

export function summaryLabel({ content }: ChatSummary): string {
  const firstLine = content.trim().split('\n', 1)[0] ?? ''
  return firstLine.length > 90 ? firstLine.slice(0, 89) + '…' : firstLine
}

export function summariesByMessage(summaries: readonly ChatSummary[]) {
  return new Map(
    summaries.flatMap((summary) =>
      summary.messageIds.map((id) => [id, summary] as const),
    ),
  )
}

export function chatPrompt(
  system: string,
  messages: readonly ChatMessage[],
  summaries: readonly ChatSummary[],
  summaryRole: ChatMessage['role'] = 'user',
): Prompt {
  const summarized = summariesByMessage(summaries)
  const context = summaries.flatMap(({ content, messageIds }) =>
    messageIds.length ? [content] : [],
  )
  // Some chat templates support a single system message.
  const systemText =
    summaryRole === 'system'
      ? [system, ...context].filter(Boolean).join('\n\n')
      : system
  return [
    { role: 'system', content: systemText },
    ...(summaryRole === 'system'
      ? []
      : context.map((content) => ({ role: summaryRole, content }))),
    ...messages
      .filter(
        (message) =>
          !isImageMessage(message) &&
          (message.id == null || !summarized.has(message.id)),
      )
      .map(({ role, content }) => ({ role, content })),
  ]
}

export function summaryPrompt(
  system: string,
  previous: readonly ChatSummary[],
  messages: Prompt,
  lastUserMessage?: string | null,
): Prompt {
  const placeholder = /\$?\{pastSummaries\}/g
  const priorText = previous.map(({ content }) => content).join('\n\n')
  const systemMessage = system.replace(placeholder, () => priorText)
  const finalMessage = lastUserMessage?.replace(placeholder, () => priorText)
  return [
    { role: 'system', content: systemMessage },
    ...previous.map(({ content }) => ({ role: 'user' as const, content })),
    ...messages.filter((message) => !isImageMessage(message)),
    ...(finalMessage?.trim()
      ? [{ role: 'user' as const, content: finalMessage }]
      : []),
  ]
}

/** Find the first prefix whose complete messages reach the token budget. */
export async function summaryPrefix<T>(
  messages: readonly T[],
  budget: number,
  countTokens: (messages: readonly T[]) => Promise<number>,
) {
  let start = 1
  let end = messages.length
  let tokens: number | undefined
  while (start < end) {
    const middle = Math.floor((start + end) / 2)
    const count = await countTokens(messages.slice(0, middle))
    if (count >= budget) {
      end = middle
      tokens = count
    } else start = middle + 1
  }
  return { selected: messages.slice(0, end), tokens }
}

export function describeSummaries(
  messages: readonly ChatMessage[],
  summaries: readonly ChatSummary[],
): ChatSummaryGroup[] {
  const positions = new Map(messages.map(({ id }, index) => [id, index]))
  return summaries.map(({ content, messageIds, details }) => ({
    content,
    messageIndexes: messageIds.map((id) => positions.get(id)!),
    ...(details && { details }),
  }))
}

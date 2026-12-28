/** A saved state's ID stays unique even when several saves share a date. */
export function defaultStateName(id: number, label: string): string {
  return `${label} #${id}`
}

/** Keep the server's local date and time without applying a timezone offset. */
export function formatStateTime(timestamp: string) {
  const date = timestamp.slice(0, 10)
  return `${date} ${timestamp.slice(11, 19)}`
}

/** Creates a negative temporary id for a message created in the browser. */
export function generateUniqueId(): number {
  return -1 * Math.abs(Date.now() + Math.floor(Math.random() * 1000000))
}

/** Returns a configured model slot only when it points to an available model. */
export function getConfiguredSlot(
  slot: number | null | undefined,
  modelCount: number,
): number | undefined {
  if (
    !Number.isInteger(slot) ||
    slot === null ||
    slot === undefined ||
    slot < 0 ||
    slot >= modelCount
  ) {
    return undefined
  }
  return slot
}

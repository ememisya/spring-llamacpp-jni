/** Detect horizontal gestures while leaving vertical scroll and multitouch alone. */
export function useHorizontalSwipe(
  onRight: () => void,
  threshold: number,
  onLeft?: () => void,
) {
  let start: Touch | undefined

  function onTouchStart(event: TouchEvent) {
    start = event.touches.length === 1 ? event.touches[0] : undefined
  }

  function cancelSwipe() {
    start = undefined
  }

  function onTouchEnd(event: TouchEvent) {
    const initial = start
    cancelSwipe()
    if (!initial) return

    const end = Array.from(event.changedTouches).find(
      (touch) => touch.identifier === initial.identifier,
    )
    if (!end) return

    const distanceX = end.clientX - initial.clientX
    const distanceY = end.clientY - initial.clientY
    if (Math.abs(distanceX) <= Math.max(threshold, Math.abs(distanceY))) return
    if (distanceX > 0) onRight()
    else onLeft?.()
  }

  return { onTouchStart, onTouchEnd, cancelSwipe }
}

export function useSwipeRight(onSwipe: () => void, threshold = 180) {
  return useHorizontalSwipe(onSwipe, threshold)
}

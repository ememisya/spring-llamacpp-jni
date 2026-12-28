/** Detect right swipes while leaving vertical scroll and multitouch alone. */
export function useSwipeRight(onSwipe: () => void, threshold = 180) {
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
    if (distanceX > Math.max(threshold, Math.abs(distanceY))) onSwipe()
  }

  return { onTouchStart, onTouchEnd, cancelSwipe }
}

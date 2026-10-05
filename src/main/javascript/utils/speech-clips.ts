import { isSpeechCapacityError } from './request'

interface RefusedClip {
  index: number
  error: unknown
}

/** Refills available slots after a clip completes and pauses when capacity is reached. */
export function renderSpeechClips(
  indices: number[],
  concurrency: number,
  render: (index: number, admitted?: () => void) => Promise<void>,
  serialAdmission = false,
): Promise<unknown[]> {
  const workers = Math.min(concurrency, indices.length)
  if (workers < 1) return Promise.resolve([])

  return new Promise((resolve) => {
    const unsubmitted = indices.values()
    const refused: RefusedClip[] = []
    const errors: unknown[] = []
    let active = 0
    let completed = 0
    let waitingForCompletion = false
    let awaitingAdmission = false

    function start(index: number) {
      active++
      const startedAfter = completed
      awaitingAdmission = serialAdmission
      let admissionPending = serialAdmission
      const admitted = serialAdmission
        ? () => {
            admissionPending = false
            awaitingAdmission = false
            fillAvailableSlots()
          }
        : undefined
      void Promise.resolve()
        .then(() => (admitted ? render(index, admitted) : render(index)))
        .then(
          () => {
            completed++
            waitingForCompletion = false
            settle()
          },
          (error: unknown) => {
            if (admissionPending) awaitingAdmission = false
            if (isSpeechCapacityError(error)) {
              refused.push({ index, error })
              // Another clip may have freed capacity before this response arrived.
              if (startedAfter === completed) waitingForCompletion = true
            } else {
              errors.push(error)
            }
            settle()
          },
        )
    }

    function fillAvailableSlots() {
      if (errors.length || waitingForCompletion) return
      while (active < workers && !awaitingAdmission) {
        const next = refused.shift()?.index ?? unsubmitted.next().value
        if (next === undefined) break
        start(next)
      }
    }

    function settle() {
      active--
      fillAvailableSlots()
      // Without an active clip, there is no completion to wait for.
      if (active === 0) {
        const waiting = refused[0]
        resolve(errors.length || !waiting ? errors : [waiting.error])
      }
    }

    fillAvailableSlots()
  })
}

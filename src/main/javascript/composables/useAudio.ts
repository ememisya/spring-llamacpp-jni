import { ref, shallowRef, watch } from 'vue'

export type AudioMessageId = string | number
const AUDIO_VOLUME_STORAGE_KEY = 'llama-chat-audio-volume'

function readInitialVolume(): number {
  if (typeof window === 'undefined') return 1
  const savedValue = window.localStorage.getItem(AUDIO_VOLUME_STORAGE_KEY)
  if (savedValue === null) return 1
  const storedVolume = Number(savedValue)
  return Number.isFinite(storedVolume)
    ? Math.min(1, Math.max(0, storedVolume))
    : 1
}

function createAudioControls() {
  const activeAudio = shallowRef<HTMLAudioElement | null>(null)
  const activeAudioId = ref<AudioMessageId | null>(null)
  const playingAudioId = ref<AudioMessageId | null>(null)
  const activeTrack = ref<string[]>([])
  const audioVolume = ref(readInitialVolume())

  watch(audioVolume, (volume) => {
    if (activeAudio.value) activeAudio.value.volume = volume
    if (typeof window !== 'undefined') {
      window.localStorage.setItem(AUDIO_VOLUME_STORAGE_KEY, String(volume))
    }
  })

  function clearTrack(audio: HTMLAudioElement, messageId: AudioMessageId) {
    if (activeAudio.value !== audio) return
    activeAudio.value = null
    activeAudioId.value = null
    if (playingAudioId.value === messageId) playingAudioId.value = null
    activeTrack.value = []
  }

  async function startAudio(
    audio: HTMLAudioElement,
    messageId: AudioMessageId,
  ): Promise<boolean> {
    try {
      await audio.play()
      return true
    } catch {
      clearTrack(audio, messageId)
      return false
    }
  }

  function startTrackClip(
    messageId: AudioMessageId,
    clipIndex: number,
  ): Promise<boolean> {
    const clip = activeTrack.value[clipIndex]
    if (!clip || activeAudioId.value !== messageId)
      return Promise.resolve(false)

    const audio = new Audio(clip)
    audio.volume = audioVolume.value
    activeAudio.value = audio
    audio.onplay = () => {
      if (activeAudio.value === audio) playingAudioId.value = messageId
    }
    audio.onpause = () => {
      if (activeAudio.value === audio && playingAudioId.value === messageId) {
        playingAudioId.value = null
      }
    }
    audio.onended = () => {
      if (activeAudio.value !== audio) return
      const nextClipIndex = clipIndex + 1
      if (nextClipIndex < activeTrack.value.length) {
        void startTrackClip(messageId, nextClipIndex)
      } else {
        clearTrack(audio, messageId)
      }
    }
    audio.onerror = () => clearTrack(audio, messageId)
    return startAudio(audio, messageId)
  }

  function playMessageAudio(
    messageId: AudioMessageId,
    audioData: string | string[],
  ): Promise<boolean> {
    stopMessageAudio()
    const clips = (Array.isArray(audioData) ? audioData : [audioData]).filter(
      Boolean,
    )
    if (clips.length === 0) return Promise.resolve(false)
    activeTrack.value = clips
    activeAudioId.value = messageId
    return startTrackClip(messageId, 0)
  }

  function toggleMessageAudio(
    messageId: AudioMessageId,
    audioData: string | string[],
  ) {
    if (activeAudio.value && activeAudioId.value === messageId) {
      if (activeAudio.value.paused) {
        void startAudio(activeAudio.value, messageId)
      } else {
        activeAudio.value.pause()
        if (playingAudioId.value === messageId) playingAudioId.value = null
      }
      return
    }
    void playMessageAudio(messageId, audioData)
  }

  function stopMessageAudio(messageId?: AudioMessageId) {
    if (messageId !== undefined && activeAudioId.value !== messageId) return
    activeAudio.value?.pause()
    activeAudio.value = null
    activeAudioId.value = null
    playingAudioId.value = null
    activeTrack.value = []
  }

  return {
    audioVolume,
    playingAudioId,
    playMessageAudio,
    toggleMessageAudio,
    stopMessageAudio,
  }
}

const sharedAudioControls = createAudioControls()

/** Shares one sequential audio track across the chat's audio controls. */
export function useAudio() {
  return {
    ...sharedAudioControls,
    playBeep,
  }
}

/** Plays the completion tone through the browser's Web Audio API. */
export function playBeep() {
  if (typeof window === 'undefined') return
  const audioWindow = window as typeof window & {
    webkitAudioContext?: typeof AudioContext
  }
  const AudioContextConstructor =
    audioWindow.AudioContext ?? audioWindow.webkitAudioContext
  if (!AudioContextConstructor) return
  const ctx = new AudioContextConstructor()
  if (ctx.state === 'suspended') {
    void ctx.resume()
  }

  const playTone = (frequency: number, startAt: number, stopAt: number) => {
    const oscillator = ctx.createOscillator()
    const gain = ctx.createGain()
    oscillator.connect(gain)
    gain.connect(ctx.destination)
    oscillator.type = 'triangle'
    oscillator.frequency.setValueAtTime(frequency, startAt)
    gain.gain.setValueAtTime(0.3, startAt)
    gain.gain.exponentialRampToValueAtTime(0.01, stopAt)
    oscillator.start(startAt)
    oscillator.stop(stopAt)
  }

  playTone(880, ctx.currentTime, ctx.currentTime + 0.15)
  playTone(1200, ctx.currentTime + 0.08, ctx.currentTime + 0.25)
}

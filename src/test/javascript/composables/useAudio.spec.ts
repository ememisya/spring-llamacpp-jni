import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { defineComponent, h } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useAudio } from '@/composables/useAudio'

class MockAudio {
  volume = 1
  paused = true
  onplay: (() => void) | null = null
  onpause: (() => void) | null = null
  onended: (() => void) | null = null
  onerror: (() => void) | null = null
  play = vi.fn(async () => {
    this.paused = false
    this.onplay?.()
  })
  pause = vi.fn(() => {
    this.paused = true
    this.onpause?.()
  })

  readonly src: string

  constructor(src: string) {
    this.src = src
    audioInstances.push(this)
  }
}

const audioInstances: MockAudio[] = []

describe('useAudio', () => {
  let audioControls: ReturnType<typeof useAudio>

  beforeEach(() => {
    audioInstances.length = 0
    vi.stubGlobal(
      'Audio',
      class extends MockAudio {
        constructor(src: string) {
          super(src)
        }
      },
    )
  })

  afterEach(() => {
    audioControls.stopMessageAudio()
    vi.unstubAllGlobals()
  })

  function mountAudioControls() {
    const Host = defineComponent({
      setup() {
        audioControls = useAudio()
        return () => h('div')
      },
    })
    return mount(Host)
  }

  it('tracks playback, pauses, and resumes the active message', async () => {
    const wrapper = mountAudioControls()
    await expect(
      audioControls.playMessageAudio(7, ['data:audio/wav;base64,AQI=']),
    ).resolves.toBe(true)
    const audioInstance = audioInstances[0]

    expect(audioControls.playingAudioId.value).toBe(7)
    expect(audioInstance?.play).toHaveBeenCalledTimes(1)

    audioControls.toggleMessageAudio(7, ['unused'])
    expect(audioInstance?.paused).toBe(true)
    expect(audioControls.playingAudioId.value).toBeNull()

    audioControls.toggleMessageAudio(7, ['unused'])
    await flushPromises()
    expect(audioInstance?.paused).toBe(false)
    expect(audioControls.playingAudioId.value).toBe(7)
    wrapper.unmount()
  })

  it('stops the previous message when another message starts', async () => {
    const wrapper = mountAudioControls()
    await audioControls.playMessageAudio(1, ['first'])
    const firstAudio = audioInstances[0]
    await audioControls.playMessageAudio(2, ['second'])

    expect(firstAudio?.pause).toHaveBeenCalledOnce()
    expect(audioInstances[1]?.play).toHaveBeenCalledOnce()
    expect(audioControls.playingAudioId.value).toBe(2)
    wrapper.unmount()
  })

  it('plays sentence clips as one pausable track', async () => {
    const wrapper = mountAudioControls()
    const clips = ['first-clip', 'second-clip']
    await audioControls.playMessageAudio(9, clips)

    expect(audioInstances).toHaveLength(1)
    expect(audioControls.playingAudioId.value).toBe(9)
    audioInstances[0].onended?.()
    await flushPromises()

    expect(audioInstances).toHaveLength(2)
    expect(audioInstances[1]?.src).toBe('second-clip')
    expect(audioControls.playingAudioId.value).toBe(9)

    audioControls.toggleMessageAudio(9, clips)
    expect(audioInstances[1]?.paused).toBe(true)
    expect(audioControls.playingAudioId.value).toBeNull()
    audioControls.toggleMessageAudio(9, clips)
    await flushPromises()
    expect(audioControls.playingAudioId.value).toBe(9)

    audioInstances[1].onended?.()
    expect(audioControls.playingAudioId.value).toBeNull()
    wrapper.unmount()
  })

  it('applies the shared volume to new and currently playing clips', async () => {
    const wrapper = mountAudioControls()
    audioControls.audioVolume.value = 0.35
    await nextTick()
    await audioControls.playMessageAudio(3, ['first', 'second'])

    expect(audioInstances[0]?.volume).toBe(0.35)
    audioControls.audioVolume.value = 0.6
    await nextTick()
    expect(audioInstances[0]?.volume).toBe(0.6)

    audioInstances[0]?.onended?.()
    await flushPromises()
    expect(audioInstances[1]?.volume).toBe(0.6)
    wrapper.unmount()
  })
})

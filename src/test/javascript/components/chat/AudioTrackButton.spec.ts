import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AudioTrackButton from '@/components/chat/AudioTrackButton.vue'
import i18n from '@/plugins/i18n'

const initialLocale = i18n.global.locale.value

class MockAudio {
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

describe('AudioTrackButton.vue', () => {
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
    vi.unstubAllGlobals()
    i18n.global.locale.value = initialLocale
  })

  it('plays, pauses, and resumes a list of clips as one track', async () => {
    const audioClips = [
      'data:audio/wav;base64,AQI=',
      'data:audio/wav;base64,AwQ=',
    ]
    const wrapper = mount(AudioTrackButton, {
      props: { messageId: 12, audioClips },
    })
    const button = wrapper.get('button[aria-label="Play assistant audio"]')

    expect(button.attributes('aria-label')).toBe('Play assistant audio')
    await button.trigger('click')
    await flushPromises()
    expect(button.attributes('aria-label')).toBe('Pause assistant audio')

    audioInstances[0].onended?.()
    await flushPromises()
    expect(audioInstances).toHaveLength(2)
    expect(audioInstances[1]?.src).toBe(audioClips[1])
    expect(button.attributes('aria-label')).toBe('Pause assistant audio')

    await button.trigger('click')
    expect(button.attributes('aria-label')).toBe('Play assistant audio')
    await button.trigger('click')
    await flushPromises()
    expect(button.attributes('aria-label')).toBe('Pause assistant audio')

    audioInstances[1].onended?.()
    await nextTick()
    expect(button.attributes('aria-label')).toBe('Play assistant audio')
    wrapper.unmount()
  })

  it('localizes its play and pause labels', async () => {
    i18n.global.locale.value = 'tr'
    const wrapper = mount(AudioTrackButton, {
      props: { messageId: 13, audioClips: ['data:audio/wav;base64,AQI='] },
    })
    const button = wrapper.get('button[aria-label="Asistan sesini oynat"]')

    expect(button.attributes('aria-label')).toBe('Asistan sesini oynat')
    expect(button.attributes('title')).toBe('Sesi oynat')
    await button.trigger('click')
    await flushPromises()
    expect(button.attributes('aria-label')).toBe('Asistan sesini duraklat')
    expect(button.attributes('title')).toBe('Sesi duraklat')
    wrapper.unmount()
  })
})

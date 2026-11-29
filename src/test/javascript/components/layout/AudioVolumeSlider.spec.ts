import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { VSlider } from 'vuetify/components'
import AudioVolumeSlider from '@/components/layout/AudioVolumeSlider.vue'
import { useAudio } from '@/composables/useAudio'
import i18n from '@/plugins/i18n'

const initialLocale = i18n.global.locale.value

describe('AudioVolumeSlider.vue', () => {
  const { audioVolume } = useAudio()

  beforeEach(() => {
    audioVolume.value = 0.37
  })

  afterEach(() => {
    audioVolume.value = 1
    i18n.global.locale.value = initialLocale
  })

  it('shows volume as a percentage and writes slider changes as a fraction', async () => {
    const wrapper = mount(AudioVolumeSlider)
    const slider = wrapper.findComponent(VSlider)

    expect(slider.exists()).toBe(true)
    expect(slider.props('modelValue')).toBe(37)
    expect(wrapper.text()).toContain('Volume 37%')

    slider.vm.$emit('update:modelValue', 64)
    await nextTick()

    expect(audioVolume.value).toBe(0.64)
    expect(slider.props('modelValue')).toBe(64)
    expect(wrapper.text()).toContain('Volume 64%')
  })

  it('localizes the slider label and accessible name', () => {
    i18n.global.locale.value = 'tr'
    const wrapper = mount(AudioVolumeSlider)
    wrapper.findComponent(VSlider)

    expect(wrapper.find('[aria-label="Ses seviyesi"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('Ses seviyesi: %37')
  })
})

import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import GoEmotionClassifier from '@/components/chat/GoEmotionClassifier.vue'

describe('GoEmotionClassifier.vue', () => {
  it('renders an emotion label, percentage, and matching bar width per score', () => {
    const wrapper = mount(GoEmotionClassifier, {
      props: {
        emotion: {
          joy: 76.4,
          sadness: 12.2,
        },
      },
    })

    expect(wrapper.findAll('.emotion-item')).toHaveLength(2)
    expect(wrapper.find('.emotion-item').text()).toContain('joy')
    expect(wrapper.find('.emotion-item').attributes('title')).toBe('joy: 76.4%')
    expect(wrapper.find('.fill').attributes('style')).toContain('width: 76.4%')
  })
})

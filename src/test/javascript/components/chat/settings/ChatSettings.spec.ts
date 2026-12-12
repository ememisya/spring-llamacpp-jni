import { mount } from '@vue/test-utils'
import { describe, it, expect } from 'vitest'
import { VNumberInput } from 'vuetify/components'
import ChatSettings from '@/components/chat/settings/ChatSettings.vue'
import ModelChatParams from '@/components/chat/settings/ModelChatParams.vue'
import {
  DEFAULT_SUMMARY_PARAMS,
  DEFAULT_TTS_PARAMS,
  type ModelChatSettings,
} from '@/types'

describe('ChatSettings.vue', () => {
  const settings: ModelChatSettings = {
    systemMessage: 'Initial System Message',
    scratchPad: '',
    contextSize: 2048,
    batchSize: 512,
    uBatchSize: 512,
    maxTokens: 512,
    softLimit: 0,
    softLimitPenalty: 1.0,
    dryAllowedLength: 2,
    dryBase: 1.75,
    dryMultiplier: 0.0,
    dryPenaltyLastN: 0,
    dynamicTemperature: 0,
    freqPenalty: 0,
    minP: 0.05,
    topK: 50,
    bannedPhrases: [],
    penaltyLastN: 64,
    presencePenalty: 0,
    repeatPenalty: 1.1,
    rngSeed: -1,
    temperature: 0.8,
  }

  it('updates the system message when a text edit is committed', async () => {
    const textSettings = {
      systemMessage: settings.systemMessage,
      scratchPad: settings.scratchPad,
    }
    const wrapper = mount(ChatSettings, { props: { settings: textSettings } })

    const textareas = wrapper.findAll('textarea:not([readonly])')
    expect(textareas).toHaveLength(2)
    expect(wrapper.findComponent(VNumberInput).exists()).toBe(false)
    textareas[0].element.value = 'Updated System Message'
    await textareas[0].trigger('input')
    expect(wrapper.emitted('update:settings')).toBeUndefined()

    await textareas[0].trigger('change')
    expect(wrapper.emitted('update:settings')).toEqual([
      [{ ...textSettings, systemMessage: 'Updated System Message' }],
    ])
  })

  it.each([
    ['maxTokens', 1024],
    ['softLimit', 500],
    ['softLimitPenalty', 5.0],
    ['topK', 25],
  ] as const)('updates %s through its numeric control', async (key, value) => {
    const current = { ...settings, [key]: 15 }
    const wrapper = mount(ModelChatParams, {
      props: {
        modelId: 42,
        settings: current,
        purpose: 'CHAT',
        summaryParams: DEFAULT_SUMMARY_PARAMS,
        ttsParams: DEFAULT_TTS_PARAMS,
      },
    })
    const numberInput = wrapper
      .findAllComponents(VNumberInput)
      .find((input) => input.props('modelValue') === 15)!
      .get('input')

    await numberInput.trigger('focus')
    numberInput.element.value = String(value)
    await numberInput.trigger('input')
    expect(wrapper.emitted('update:settings')).toBeUndefined()

    await numberInput.trigger('change')
    expect(wrapper.emitted('update:settings')).toEqual([
      [{ ...current, [key]: value }],
    ])
  })
})

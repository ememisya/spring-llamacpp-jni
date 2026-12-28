import { flushPromises, mount } from '@vue/test-utils'
import MockAdapter from 'axios-mock-adapter'
import { afterEach, expect, it, vi } from 'vitest'
import SessionSettings from '@/components/layout/SessionSettings.vue'
import { ready, sessionFailed } from '@/composables/useSession'
import { identity, workspaceKey } from '@/utils/workspace'
import request from '@/utils/request'

afterEach(() => {
  ready.value = false
  sessionFailed.value = false
  identity.value = undefined
  localStorage.clear()
  sessionStorage.clear()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

it('preserves the active session on a dropped logout request and clears only its own cache after success', async () => {
  identity.value = { id: 'one', username: 'Robin' }
  ready.value = true
  const mock = new MockAdapter(request)
  const reload = vi
    .spyOn(window.location, 'reload')
    .mockImplementation(() => {})
  const deleteDatabase = vi.fn()
  vi.stubGlobal('indexedDB', { deleteDatabase })
  const key = workspaceKey('spring-llamacpp-jni')
  const turn = workspaceKey('spring-llamacpp-jni-chat-turn')
  localStorage.setItem(key, 'current')
  localStorage.setItem('spring-llamacpp-jni:two', 'other')
  sessionStorage.setItem(turn, 'pending')
  mock.onDelete('session').networkErrorOnce().onDelete('session').reply(200)
  const wrapper = mount(SessionSettings)
  try {
    const end = wrapper
      .findAll('button')
      .find((b) => b.text().includes('End Session'))!
    await end.trigger('click')
    await flushPromises()
    expect(sessionFailed.value).toBe(true)
    expect(ready.value).toBe(true)
    expect(reload).not.toHaveBeenCalled()
    expect(localStorage.getItem(key)).toBe('current')
    await end.trigger('click')
    await flushPromises()
    expect(reload).toHaveBeenCalledOnce()
    expect(ready.value).toBe(false)
    expect(deleteDatabase).toHaveBeenCalledWith('spring-llamacpp-jni-audio:one')
    expect(localStorage.getItem(key)).toBeNull()
    expect(sessionStorage.getItem(turn)).toBeNull()
    expect(localStorage.getItem('spring-llamacpp-jni:two')).toBe('other')
  } finally {
    wrapper.unmount()
    mock.restore()
  }
})

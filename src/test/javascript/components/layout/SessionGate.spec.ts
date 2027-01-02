import { flushPromises, mount } from '@vue/test-utils'
import MockAdapter from 'axios-mock-adapter'
import { createPinia, disposePinia, setActivePinia } from 'pinia'
import { afterEach, describe, expect, it } from 'vitest'
import App from '@/App.vue'
import SettingsMenu from '@/components/layout/SettingsMenu.vue'
import ChatBubble from '@/components/chat/ChatBubble.vue'
import SessionGate from '@/components/layout/SessionGate.vue'
import ChatAvatar from '@/components/chat/ChatAvatar.vue'
import { enterSession, ready } from '@/composables/useSession'
import { useChatStore } from '@/store/chatStore'
import { useModelCatalogStore } from '@/store/modelCatalogStore'
import request from '@/utils/request'
import { identity, profile, workspaceKey } from '@/utils/workspace'

describe('named browser sessions', () => {
  afterEach(() => {
    identity.value = undefined
    profile.value = {}
    ready.value = false
    delete request.defaults.headers.common['X-Workspace']
    localStorage.clear()
  })

  it('shows progress while restoring a cookie without flashing a username form', async () => {
    const mock = new MockAdapter(request)
    mock.onGet('session').reply(200, null)
    const wrapper = mount(App, { global: { stubs: { RouterView: true } } })
    try {
      await wrapper.vm.$nextTick()
      expect(wrapper.find('[role="progressbar"]').exists()).toBe(true)
      expect(wrapper.find('input').exists()).toBe(false)
      await flushPromises()
      expect(wrapper.find('input').exists()).toBe(true)
    } finally {
      wrapper.unmount()
      mock.restore()
    }
  })

  it('places both names below their avatars and keeps the login in settings', async () => {
    identity.value = { id: 'id', username: 'Login only' }
    profile.value = {
      displayName: 'River',
      assistantName: 'Echo',
      userAvatar: 'data:image/jpeg;base64,AA==',
    }
    for (const role of ['user', 'assistant'] as const) {
      const row = mount(ChatBubble, {
        props: { role },
        slots: { default: 'Reply' },
      })
      expect(row.get('.chat-avatar + .avatar-name').text()).toBe(
        role === 'user' ? 'River' : 'Echo',
      )
      expect(row.get('.chat-bubble').text()).toBe('Reply')
      row.unmount()
    }
    const menu = mount(SettingsMenu, {
      props: { exportDisabled: false, importDisabled: false },
      global: { stubs: { Teleport: true } },
    })
    try {
      await menu.get('button').trigger('click')
      await flushPromises()
      expect(menu.get('.session-name').text()).toBe('Login only')
      expect(menu.get('.session-profile img').attributes('src')).toBe(
        profile.value.userAvatar,
      )
      const profileButton = menu
        .findAll('button')
        .find((b) => b.text().includes('Profile settings'))!
      await profileButton.trigger('click')
      await flushPromises()
      const field = menu.get<HTMLInputElement>(
        'input[placeholder="Login only"]',
      )
      expect(field.element.value).toBe('River')
      await field.setValue('Forest')
      expect(profile.value.displayName).toBe('Forest')
      expect(identity.value.username).toBe('Login only')
    } finally {
      menu.unmount()
    }
  })

  it('waits for a nonempty username and never silently claims a previous session', async () => {
    const mock = new MockAdapter(request)
    const wrapper = mount(SessionGate)
    try {
      mock.onGet('session').reply(200, null)
      localStorage.setItem('username', 'Old name')
      await enterSession()
      await wrapper.get('input').setValue('  ')
      await wrapper.get('form').trigger('submit')
      expect(wrapper.get('button').attributes('disabled')).toBeDefined()
      expect(mock.history.post).toHaveLength(0)
      expect(ready.value).toBe(false)
    } finally {
      mock.restore()
      wrapper.unmount()
    }
  })

  it('restores the live browser snapshot, keeping the username separate from the profile', async () => {
    const mock = new MockAdapter(request)
    const pinia = createPinia()
    setActivePinia(pinia)
    const wrapper = mount(SessionGate, { global: { plugins: [pinia] } })
    const user = { id: 'lease-1', username: 'Alice' }
    mock.onPost('session').reply(200, user)
    const message = { id: 'm1', role: 'assistant', content: 'Hello' }
    mock.onGet('session/browser').reply(200, {
      selectedModelId: 42,
      modelSettings: { ...useModelCatalogStore().modelSettings },
      pending: null,
      messages: [message],
      summaries: [],
      summaryPause: null,
      draftReferences: [],
      preferences: {
        assistantName: 'Echo',
        displayName: 'River',
        userAvatar: 'data:image/jpeg;base64,aQ==',
        theme: 'dark',
      },
    })
    try {
      localStorage.setItem(
        'spring-llamacpp-jni:other',
        '{"chatList":[{"role":"user","content":"private"}]}',
      )
      await wrapper.get('input').setValue('  Alice  ')
      await wrapper.get('form').trigger('submit')
      await flushPromises()
      expect(JSON.parse(mock.history.post[0].data)).toEqual({
        username: 'Alice',
      })
      expect(ready.value).toBe(true)
      expect(identity.value).toEqual(user)
      expect(profile.value).not.toHaveProperty('username')
      expect(useModelCatalogStore().selectedModelId).toBe(42)
      expect(useChatStore().messages).toEqual([message])
      expect(workspaceKey('chat')).toBe('chat:lease-1')
      const avatar = mount(ChatAvatar)
      expect(avatar.get('img').attributes('alt')).toBe('River')
      await avatar.setProps({ assistant: true })
      expect(avatar.attributes('title')).toBe('Echo')
      avatar.unmount()
    } finally {
      mock.restore()
      wrapper.unmount()
      disposePinia(pinia)
    }
  })
})
